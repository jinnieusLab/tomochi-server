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
 * presence:rest:{userId}:{sessionId}  → restingSinceMillis              TTL 24시간, 쉬는 중·자리 비움일 때만
 * presence:expiry  (정렬 집합) {userId}:{sessionId} → 하트비트가 없으면 오프라인이 되는 시각
 * </pre>
 * 기기(세션)마다 필드 하나라, 하트비트가 끊긴 기기만 저절로 사라져요. 앱이 비정상 종료돼도 90초 뒤 정리돼요.
 * <p>
 * 작업 시작 시각은 따로 5분 더 남겨 둬요. 연결이 끊기면 기기 필드는 바로 지워지는데(친구에게 오프라인으로 보이게),
 * 서버 재시작·네트워크 끊김 뒤 다시 붙었을 때 "새로 작업 시작"으로 보고 0분부터 세지 않게요.
 * 쉬는 중·자리 비움으로 바뀌면 지워서, 그다음 작업은 새 시각부터 세요.
 * <p>
 * 쉬기 시작한 시각(restingSince)은 작업 중이 아니게 된 순간이에요. 쉬는 중과 자리 비움은 화면에서 둘 다 "쉬는 중"이라
 * 둘 사이를 오가도 이어 써요. 없으면 앱이 목록을 받은 순간을 기준으로 잡아 매번 "방금 전"이 됐어요.
 * 앱이 마지막 입력 시각을 알려 주면 그 시각이 기준이고, 모르면(예전 앱) 쉬는 중이 된 순간을 써요.
 * 예전 앱을 위해 유예 키는 24시간 둬요. 덮어 둔 맥은 10~20분마다 잠깐 깨어 하트비트를 보내는데,
 * 5분만 기억하면 그때마다 "방금 쉬기 시작"으로 다시 세서 오래 쉰 친구가 "1분 전"으로 보였어요.
 * <p>
 * 필드가 TTL로 사라지는 건 조용해서 친구에게 알릴 수 없어요. 그래서 사라질 시각을 정렬 집합에 따로 적어 두고
 * {@link #claimExpired}로 지난 기기를 꺼내요 (Redis 만료 알림은 놓치면 다시 오지 않아 쓰지 않아요).
 */
@Component
@RequiredArgsConstructor
public class PresenceStore {

	public static final Duration TTL = Duration.ofSeconds(90);
	/** 연결이 끊겼다 다시 붙어도 작업 시작 시각을 이어 쓰는 시간. 배포 재시작보다 넉넉하게. */
	public static final Duration RECONNECT_GRACE = Duration.ofMinutes(5);
	/** 쉬기 시작 시각을 이어 쓰는 시간. 밤새 덮어 둔 맥이 잠깐씩 깨도 이어지게. */
	public static final Duration REST_GRACE = Duration.ofHours(24);
	/** 지난 초를 반올림해 받아 하트비트마다 1~2초씩 흔들려요. 이만큼은 같은 시각으로 봐서 친구에게 다시 알리지 않아요. */
	private static final Duration LAST_INPUT_TOLERANCE = Duration.ofSeconds(10);
	private static final int EXPIRED_BATCH = 200;
	private static final String EXPIRY_KEY = "presence:expiry";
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
			local restGrace, lastInput, tolerance = ARGV[7], ARGV[8], tonumber(ARGV[9])
			local since, resting = '', ''
			local function continueRest(kept)
			    if lastInput == '' or math.abs(tonumber(kept) - tonumber(lastInput)) <= tolerance then
			        return kept
			    end
			    return lastInput
			end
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
			    resting = lastInput ~= '' and lastInput or now
			    if previous then
			        local prevStatus = string.match(previous, '^([^|]*)|')
			        local prevResting = string.match(previous, '^[^|]*|[^|]*|[^|]*|[^|]*|([^|]*)$')
			        if prevStatus ~= 'WORKING' and prevResting and prevResting ~= '' then
			            resting = continueRest(prevResting)
			        end
			    else
			        local kept = redis.call('GET', KEYS[3])
			        if kept then
			            resting = continueRest(kept)
			        end
			    end
			    redis.call('SET', KEYS[3], resting, 'EX', restGrace)
			end
			redis.call('HSET', KEYS[1], ARGV[1], status .. '|' .. ARGV[3] .. '|' .. since .. '|' .. now .. '|' .. resting)
			redis.call('HEXPIRE', KEYS[1], ttl, 'FIELDS', 1, ARGV[1])
			redis.call('EXPIRE', KEYS[1], ttl)
			redis.call('ZADD', KEYS[4], tonumber(now) + tonumber(ttl) * 1000, ARGV[10])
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

	/**
	 * 만료된 기기를 꺼내면서 지워요. 한 번에(원자적으로) 해야, 꺼내고 지우는 사이에 온 하트비트가 새로 적은 시각을
	 * 지우지 않고, 서버가 여러 대여도 한 대만 알려요.
	 */
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> CLAIM_EXPIRED = RedisScript.of("""
			local expired = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[1], 'WITHSCORES', 'LIMIT', 0, ARGV[2])
			for i = 1, #expired, 2 do
			    redis.call('ZREM', KEYS[1], expired[i])
			end
			return expired
			""", List.class);

	/**
	 * 기기 상태와 만료 예약을 같이 지워요. 따로 지우면 그 사이에 온 하트비트가 상태는 남기고 만료 예약만 잃어서,
	 * 나중에 조용히 끊겨도 친구에게 오프라인을 알리지 못해요.
	 */
	private static final RedisScript<Long> REMOVE = RedisScript.of("""
			redis.call('ZREM', KEYS[2], ARGV[2])
			return redis.call('HDEL', KEYS[1], ARGV[1])
			""", Long.class);

	private final StringRedisTemplate redisTemplate;

	/** 하트비트가 끊겨 만료된 기기. {@code lastActiveAt}: 쉬던 중이면 쉬기 시작, 작업 중이었으면 마지막 하트비트 */
	public record Expired(Long userId, Instant lastActiveAt) {
	}

	/** @return 이 기기의 workingSince (작업 중이 아니면 null) */
	public Instant update(Long userId, String sessionId, PresenceStatus status, StatusIcon icon, Instant now) {
		return update(userId, sessionId, status, icon, null, now);
	}

	/**
	 * @param lastInputAt 마지막 입력 시각. 모르면(예전 앱) null
	 * @return 이 기기의 workingSince (작업 중이 아니면 null)
	 */
	public Instant update(Long userId, String sessionId, PresenceStatus status, StatusIcon icon, Instant lastInputAt,
			Instant now) {
		String since = redisTemplate.execute(UPDATE,
				List.of(KEY_PREFIX + userId, SINCE_KEY_PREFIX + userId + ":" + sessionId,
						REST_KEY_PREFIX + userId + ":" + sessionId, EXPIRY_KEY),
				sessionId, status.name(), icon != null ? icon.name() : "", String.valueOf(now.toEpochMilli()),
				String.valueOf(TTL.toSeconds()), String.valueOf(RECONNECT_GRACE.toSeconds()),
				String.valueOf(REST_GRACE.toSeconds()), lastInputAt != null ? String.valueOf(lastInputAt.toEpochMilli()) : "",
				String.valueOf(LAST_INPUT_TOLERANCE.toMillis()), userId + ":" + sessionId);
		return since == null || since.isEmpty() ? null : Instant.ofEpochMilli(Long.parseLong(since));
	}

	/**
	 * 기기 하나의 상태를 지워요. 그 기기의 WebSocket이 끊겼을 때 90초를 기다리지 않고 오프라인으로 보이게요.
	 * 작업·쉬기 시작 시각(유예 키)은 남겨 둬서, 곧 다시 붙으면 이어서 세요.
	 */
	public void remove(Long userId, String sessionId) {
		redisTemplate.execute(REMOVE, List.of(KEY_PREFIX + userId, EXPIRY_KEY), sessionId, userId + ":" + sessionId);
	}

	/** 하트비트가 90초 넘게 끊긴 기기들을 한 번씩만 꺼내요. 많으면 나머지는 다음 번에 */
	public List<Expired> claimExpired(Instant now) {
		List<?> claimed = redisTemplate.execute(CLAIM_EXPIRED, List.of(EXPIRY_KEY),
				String.valueOf(now.toEpochMilli()), String.valueOf(EXPIRED_BATCH));
		List<Expired> expired = new ArrayList<>();
		for (int i = 0; i < claimed.size(); i += 2) {
			String device = (String) claimed.get(i);
			Instant lastHeartbeat = Instant.ofEpochMilli((long) Double.parseDouble((String) claimed.get(i + 1))).minus(TTL);
			String resting = redisTemplate.opsForValue().get(REST_KEY_PREFIX + device);
			expired.add(new Expired(Long.valueOf(device.substring(0, device.indexOf(':'))),
					resting != null ? Instant.ofEpochMilli(Long.parseLong(resting)) : lastHeartbeat));
		}
		return expired;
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
