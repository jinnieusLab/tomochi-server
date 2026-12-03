package com.tomochi.presence.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;

/**
 * 한 사용자의 지금 상태. 기기가 여러 대면 합쳐요: 하나라도 작업 중이면 작업 중, 작업 시작은 가장 이른 기기.
 *
 * 모두 작업 중이 아니면 쉬기 시작은 가장 이른 기기 (나중에 켠 기기는 켠 순간부터라 실제보다 늦어요).
 *
 * @param workingSince 작업 중으로 바뀐 순간. 작업 중이 아니면 null
 * @param restingSince 작업 중이 아니게 된 순간 (쉬는 중·자리 비움). 작업 중이거나 오프라인이면 null
 */
public record Presence(PresenceStatus status, StatusIcon icon, Instant workingSince, Instant restingSince) {

	public static final Presence OFFLINE = new Presence(PresenceStatus.OFFLINE, null, null, null);

	/** 기기 하나의 상태 */
	public record Device(PresenceStatus status, StatusIcon icon, Instant workingSince, Instant updatedAt,
			Instant restingSince) {
	}

	public static Presence merge(Collection<Device> devices) {
		if (devices.isEmpty()) {
			return OFFLINE;
		}
		Device best = devices.stream()
				.min(Comparator.comparingInt((Device device) -> rank(device.status()))
						.thenComparing(device -> device.workingSince() != null ? device.workingSince() : Instant.MAX))
				.orElseThrow();
		if (best.status() != PresenceStatus.WORKING) {
			// 쉬는 중·자리 비움에는 아이콘을 보여주지 않아요.
			Instant restingSince = devices.stream()
					.map(Device::restingSince)
					.filter(java.util.Objects::nonNull)
					.min(Comparator.naturalOrder())
					.orElse(null);
			return new Presence(best.status(), null, null, restingSince);
		}
		return new Presence(PresenceStatus.WORKING, best.icon(), best.workingSince(), null);
	}

	private static int rank(PresenceStatus status) {
		return switch (status) {
			case WORKING -> 0;
			case RESTING -> 1;
			case AWAY -> 2;
			case OFFLINE -> 3;
		};
	}
}
