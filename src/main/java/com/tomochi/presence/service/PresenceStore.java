package com.tomochi.presence.service;

import com.tomochi.presence.domain.Presence;
import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.domain.StatusIcon;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import java.nio.charset.StandardCharsets;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 접속 상태를 Redis에 둬요. 자주 바뀌고 잃어버려도 괜찮은 값이라 DB에 쓰지 않아요.
 *
 * <pre>
 * presence:{userId}  (해시)
 *   {sessionId} → "STATUS|ICON|workingSinceMillis|updatedAtMillis|restingSinceMillis"   필드마다 TTL 90초 (HEXPIRE, Redis 7.4+)
 * presence:since:{userId}:{sessionId} → workingSinceMillis              TTL 5분, 작업 중일 때만
 * presence:rest:{userId}:{sessionId}  → restingSinceMillis              TTL 5분, 쉬는 중·자리 비움일 때만
 * </pre>
 * 기기(세션)마다 필드 하나라, 하트비트가 끊긴 기기만 저절로 사라져요. 앱이 비정상 종료돼도 90초 뒤 정리돼요.
 * <p>
 * 작업 시작 시각은 따로 5분 더 남겨 둬요. 연결이 끊기면 기기 필드는 바로 지워지는데(친구에게 오프라인으로 보이게),
 * 서버 재시작·네트워크 끊김 뒤 다시 붙었을 때 "새로 작업 시작"으로 보고 0분부터 세지 않게요.
 * 쉬는 중·자리 비움으로 바뀌면 지워서, 그다음 작업은 새 시각부터 세요.
 * <p>
 * 쉬기 시작한 시각(restingSince)은 작업 중이 아니게 된 순간이에요. 쉬는 중과 자리 비움은 화면에서 둘 다 "쉬는 중"이라
 * 둘 사이를 오가도 이어 써요. 없으면 앱이 목록을 받은 순간을 기준으로 잡아 매번 "방금 전"이 됐어요.
 * 작업 시작 시각처럼 5분 유예 키를 둬요. 쉬는 동안은 맥이 잠들거나 App Nap으로 하트비트가 늦어 기기 필드가
 * 사라지기 쉬운데, 그때마다 "방금 쉬기 시작"으로 다시 세면 오래 쉰 친구가 "1분 전"으로 보였어요.
 */
@Component
@RequiredArgsConstructor
public class PresenceStore {

	public static final Duration TTL = Duration.ofSeconds(90);
	/** 연결이 끊겼다 다시 붙어도 작업 시작 시각을 이어 쓰는 시간. 배포 재시작보다 넉넉하게. */
	public static final Duration RECONNECT_GRACE = Duration.ofMinutes(5);
	private static final String KEY_PREFIX = "presence:";
	private static final String SINCE_KEY_PREFIX = "presence:since:";
	private static final String REST_KEY_PREFIX = "presence:rest:";

	/**
	 * 이전 값을 읽어 workingSince를 정하고 쓰는 것까지 한 번에(원자적으로) 해요.
	 * 작업 중이 아니었다가 작업 중이 될 때만 workingSince를 지금으로 정하고, 계속 작업 중이면 그대로 둬요.
	 * 기기 필드가 없으면(끊겼다 다시 붙음) 유예 키(KEYS[2])에 남은 시각을 이어 써요.
	 * 작업 중이 아니면 반대로 restingSince를 정해요: 이미 작업 중이 아니었으면 그대로, 작업 중이었거나 처음이면 지금.
	 * 기기 필드가 없으면 쉬기 유예 키(KEYS[3])에 남은 시각을 이어 써요. 두 유예 키는 하나만 남아요(상태가 바뀌면 다른 쪽을 지워요).
	 */
	private static final RedisScript<String> UPDATE = RedisScript.of("""
			local previous = redis.call('HGET', KEYS[1], ARGV[1])
			local status, now, ttl, grace = ARGV[2], ARGV[4], ARGV[5], ARGV[6]
			local since, resting = '', ''
			if status == 'WORKING' then
			    since = now
			    if previous then
			        local prevStatus, _, prevSince = string.match(previous, '^([^|]*)|([^|]*)|([^|]*)|')
			        if prevStatus == 'WORKING' and prevSince ~= '' then
			            since = prevSince
			        end
			    else
			        local kept = redis.call('GET', KEYS[2])
			        if kept then
			            since = kept
			        end
			    end
			    redis.call('SET', KEYS[2], since, 'EX', grace)
			    redis.call('DEL', KEYS[3])
			else
			    redis.call('DEL', KEYS[2])
			    resting = now
			    if previous then
			        local prevStatus = string.match(previous, '^([^|]*)|')
			        local prevResting = string.match(previous, '^[^|]*|[^|]*|[^|]*|[^|]*|([^|]*)$')
			        if prevStatus ~= 'WORKING' and prevResting and prevResting ~= '' then
			            resting = prevResting
			        end
			    else
			        local kept = redis.call('GET', KEYS[3])
			        if kept then
			            resting = kept
			        end
			    end
			    redis.call('SET', KEYS[3], resting, 'EX', grace)
			end
			redis.call('HSET', KEYS[1], ARGV[1], status .. '|' .. ARGV[3] .. '|' .. since .. '|' .. now .. '|' .. resting)
			redis.call('HEXPIRE', KEYS[1], ttl, 'FIELDS', 1, ARGV[1])
			redis.call('EXPIRE', KEYS[1], ttl)
			return since
			""", String.class);

	/**
	 * 모든 기기의 아이콘만 바꿔요. 해시 필드를 덮어쓰면 그 필드의 TTL이 지워져서, 남은 TTL을 읽어 다시 걸어요.
	 */
	private static final RedisScript<Long> CHANGE_ICON = RedisScript.of("""
			local fields = redis.call('HGETALL', KEYS[1])
			local changed = 0
			for i = 1, #fields, 2 do
			    local field, value = fields[i], fields[i + 1]
			    local status, _, rest = string.match(value, '^([^|]*)|([^|]*)|(.*)$')
			    local ttl = redis.call('HTTL', KEYS[1], 'FIELDS', 1, field)[1]
			    if status and ttl > 0 then
			        redis.call('HSET', KEYS[1], field, status .. '|' .. ARGV[1] .. '|' .. rest)
			        redis.call('HEXPIRE', KEYS[1], ttl, 'FIELDS', 1, field)
			        changed = changed + 1
			    end
			end
			return changed
			""", Long.class);

	private final StringRedisTemplate redisTemplate;

	/** @return 이 기기의 workingSince (작업 중이 아니면 null) */
	public Instant update(Long userId, String sessionId, PresenceStatus status, StatusIcon icon, Instant now) {
		String since = redisTemplate.execute(UPDATE,
				List.of(KEY_PREFIX + userId, SINCE_KEY_PREFIX + userId + ":" + sessionId,
						REST_KEY_PREFIX + userId + ":" + sessionId),
				sessionId, status.name(), icon != null ? icon.name() : "", String.valueOf(now.toEpochMilli()),
				String.valueOf(TTL.toSeconds()), String.valueOf(RECONNECT_GRACE.toSeconds()));
		return since == null || since.isEmpty() ? null : Instant.ofEpochMilli(Long.parseLong(since));
	}

	/**
	 * 기기 하나의 상태를 지워요. 그 기기의 WebSocket이 끊겼을 때 90초를 기다리지 않고 오프라인으로 보이게요.
	 * 작업·쉬기 시작 시각(유예 키)은 남겨 둬서, 곧 다시 붙으면 이어서 세요.
	 */
	public void remove(Long userId, String sessionId) {
		redisTemplate.opsForHash().delete(KEY_PREFIX + userId, sessionId);
	}

	/** 지금 접속 중인 기기들의 아이콘을 바로 바꿔요. 다음 하트비트를 기다리지 않고 친구에게 보여요. */
	public void changeIcon(Long userId, StatusIcon icon) {
		redisTemplate.execute(CHANGE_ICON, List.of(KEY_PREFIX + userId), icon != null ? icon.name() : "");
	}

	/** 여러 사람의 상태를 한 번에(pipeline) 읽어요. 친구 목록을 보여줄 때 친구 수만큼 왕복하지 않게요. */
	public Map<Long, Presence> findAll(List<Long> userIds, Instant now) {
		// 결과는 템플릿이 문자열로 바꿔 돌려줘요 (Map<String, String>).
		List<Object> replies = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
			for (Long userId : userIds) {
				connection.hashCommands().hGetAll((KEY_PREFIX + userId).getBytes(StandardCharsets.UTF_8));
			}
			return null;
		});
		Map<Long, Presence> presences = new HashMap<>();
		for (int i = 0; i < userIds.size(); i++) {
			@SuppressWarnings("unchecked")
			Map<String, String> fields = (Map<String, String>) replies.get(i);
			presences.put(userIds.get(i), Presence.merge(devices(fields, now)));
		}
		return presences;
	}

	/**
	 * 한 사람의 상태를 {@code HGETALL} 한 번으로 읽어요.
	 * {@link #findAll}을 거치지 않는 이유: 파이프라인은 전용 연결이 필요해 풀에서 빌려야 하는데,
	 * 한 사람을 읽는 하트비트까지 풀을 쓰면 풀이 붐빌 때 하트비트가 대기 시간 초과로 실패해요 (docs/load-test.md).
	 * 이렇게 읽으면 모든 요청이 같이 쓰는 공유 연결로 가서 풀을 빌리지 않아요.
	 */
	public Presence find(Long userId, Instant now) {
		Map<String, String> fields = redisTemplate.<String, String>opsForHash().entries(KEY_PREFIX + userId);
		return Presence.merge(devices(fields, now));
	}

	private static Instant instant(String[] parts, int index) {
		return parts.length > index && !parts[index].isEmpty() ? Instant.ofEpochMilli(Long.parseLong(parts[index])) : null;
	}

	private static List<Presence.Device> devices(Map<String, String> fields, Instant now) {
		List<Presence.Device> devices = new ArrayList<>();
		if (fields == null) {
			return devices;
		}
		for (String value : fields.values()) {
			String[] parts = value.split("\\|", -1);
			Instant updatedAt = Instant.ofEpochMilli(Long.parseLong(parts[3]));
			// HEXPIRE가 지우기 직전의 필드도 거르려고 한 번 더 봐요.
			if (updatedAt.plus(TTL).isBefore(now)) {
				continue;
			}
			devices.add(new Presence.Device(
					PresenceStatus.valueOf(parts[0]),
					parts[1].isEmpty() ? null : StatusIcon.valueOf(parts[1]),
					instant(parts, 2),
					updatedAt,
					// 배포 직전에 쓴 4칸짜리 값에는 없어요
					instant(parts, 4)));
		}
		return devices;
	}
}
