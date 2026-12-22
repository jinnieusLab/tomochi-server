package com.tomochi.presence.service;

import com.tomochi.global.error.BusinessException;
import com.tomochi.global.security.AuthUser;
import com.tomochi.presence.domain.Presence;
import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.dto.PresenceRequest;
import com.tomochi.presence.error.PresenceErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 하트비트. 앱은 상태가 바뀔 때 바로, 바뀌지 않아도 30초마다 보내요.
 *
 * <p>{@code users.last_seen_at}은 오프라인 친구의 "쉬는 중 · 3시간 전"에 써요. 하트비트가 온 시각이 아니라
 * <b>사람이 마지막으로 맥을 쓴 시각</b>이에요. 덮어 둔 맥도 잠깐씩 깨어 하트비트를 보내서, 온 시각을 쓰면
 * 밤새 안 쓴 친구가 "5분 전"으로 보였어요. 뒤로는 가지 않고, 작업 중엔 5분에 한 번만 써요(30초마다 DB에 쓰지 않게).
 * 쉬는 동안은 마지막 입력 시각이 그대로라 한 번만 쓰여요.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PresenceService {

	static final Duration LAST_SEEN_PRECISION = Duration.ofMinutes(5);
	/** 앱이 보낸 지난 초의 상한. 터무니없는 값으로 시각 계산이 넘치지 않게. */
	private static final long MAX_IDLE_SECONDS = Duration.ofDays(30).toSeconds();

	private final PresenceStore presenceStore;
	private final PresenceNotifier presenceNotifier;
	private final JdbcTemplate jdbcTemplate;
	private final Clock clock;

	public void heartbeat(AuthUser user, PresenceRequest request) {
		if (request.status() == PresenceStatus.OFFLINE) {
			throw new BusinessException(PresenceErrorCode.INVALID_PRESENCE_STATUS);
		}
		Instant now = clock.instant();
		Instant lastInputAt = lastInputAt(request.idleSeconds(), now);
		Presence before = presenceStore.find(user.userId(), now);
		presenceStore.update(user.userId(), user.sessionId(), request.status(), request.icon(), lastInputAt, now);
		Presence after = presenceStore.find(user.userId(), now);
		// 알림이 먼저예요. 시각 저장이 실패해 알림을 놓치면, 다음 하트비트는 전후 상태가 같아서 다시 알리지 않아요.
		presenceNotifier.notifyIfChanged(user.userId(), before, after);
		if (request.status() == PresenceStatus.WORKING) {
			touchLastSeen(user.userId(), lastInputAt != null ? lastInputAt : now, LAST_SEEN_PRECISION);
		} else if (after.restingSince() != null) {
			touchLastSeen(user.userId(), after.restingSince(), Duration.ZERO);
		}
	}

	/** 기기의 실시간 연결이 끊겼어요. 그 기기 상태를 바로 지우고, 친구에게 보이는 값이 바뀌었으면 알려요. */
	public void disconnected(AuthUser user) {
		Instant now = clock.instant();
		Presence before = presenceStore.find(user.userId(), now);
		presenceStore.remove(user.userId(), user.sessionId());
		Presence after = presenceStore.find(user.userId(), now);
		Instant lastSeenAt = null;
		if (before.status() != PresenceStatus.OFFLINE && after.status() == PresenceStatus.OFFLINE) {
			touchLastSeen(user.userId(), before.restingSince() != null ? before.restingSince() : now, Duration.ZERO);
			lastSeenAt = findLastSeen(user.userId());
		}
		presenceNotifier.notifyIfChanged(user.userId(), before, after, lastSeenAt);
	}

	/**
	 * 하트비트가 끊겨 만료된 기기를 친구에게 알려요. 연결이 끊긴 걸 서버가 못 본 경우(HTTP로만 하트비트를 보냈거나
	 * 서버가 재시작됐을 때)엔 알림이 없어서, 친구 화면에 "작업 중"이 계속 남았어요.
	 */
	public void expireStale() {
		Instant now = clock.instant();
		for (PresenceStore.Expired expired : presenceStore.claimExpired(now)) {
			try {
				notifyExpired(expired, now);
			} catch (RuntimeException e) {
				// 이미 꺼낸 기기들이라, 한 건이 실패해도 나머지는 알려야 해요.
				log.warn("만료 알림 실패: userId={}", expired.userId(), e);
			}
		}
	}

	private void notifyExpired(PresenceStore.Expired expired, Instant now) {
		Long userId = expired.userId();
		touchLastSeen(userId, expired.lastActiveAt(), Duration.ZERO);
		Presence current = presenceStore.find(userId, now);
		sendCurrent(userId, current);
		// 읽고 보내는 사이에 하트비트가 와서 먼저 알렸으면, 방금 보낸 옛 상태가 그 알림을 덮어요.
		// 하트비트는 저장한 뒤에 알리니까, 보낸 뒤 다시 읽으면 바뀐 상태가 보여요.
		Presence latest = presenceStore.find(userId, clock.instant());
		if (!latest.equals(current)) {
			sendCurrent(userId, latest);
		}
	}

	private void sendCurrent(Long userId, Presence current) {
		presenceNotifier.notifyCurrent(userId, current,
				current.status() == PresenceStatus.OFFLINE ? findLastSeen(userId) : null);
	}

	private static Instant lastInputAt(Long idleSeconds, Instant now) {
		return idleSeconds == null ? null : now.minusSeconds(Math.clamp(idleSeconds, 0, MAX_IDLE_SECONDS));
	}

	/** 저장된 값보다 {@code precision} 넘게 나중일 때만 바꿔요. */
	private void touchLastSeen(Long userId, Instant at, Duration precision) {
		LocalDateTime atUtc = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
		jdbcTemplate.update("UPDATE users SET last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)",
				atUtc, userId, atUtc.minus(precision));
	}

	private Instant findLastSeen(Long userId) {
		return jdbcTemplate.queryForList("SELECT last_seen_at FROM users WHERE id = ?", LocalDateTime.class, userId).stream()
				.filter(Objects::nonNull)
				.findFirst()
				.map(at -> at.toInstant(ZoneOffset.UTC))
				.orElse(null);
	}
}
