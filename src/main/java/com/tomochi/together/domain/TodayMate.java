package com.tomochi.together.domain;

import com.tomochi.activity.domain.TimeRange;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 오늘의 메이트: 오늘 나와 겹친 시간이 가장 긴 친구 한 명.
 *
 * <p>순위표가 되지 않게 한 명만 골라요. 겹친 시간이 {@link #MINIMUM} 미만이면 아무도 고르지 않아요
 * (1분 겹친 친구가 "메이트"로 뜨면 어색해요). 동점이면 먼저 겹치기 시작한 친구, 그것도 같으면 id가 작은 친구예요.
 */
public final class TodayMate {

	public static final Duration MINIMUM = Duration.ofMinutes(10);

	private static final Comparator<Candidate> ORDER = Comparator.comparingLong(Candidate::seconds).reversed()
			.thenComparing(Candidate::firstStart)
			.thenComparing(Candidate::friendId);

	private TodayMate() {
	}

	/**
	 * 한 친구와 오늘 겹친 구간들을 후보로 만들어요. 겹침이 없으면 비어 있어요.
	 *
	 * <p>구간마다 초로 바꾸면 소수 초가 구간 수만큼 버려져요 (899.9초 + 900.1초 = 1799초). 그래서 다 더한 뒤 한 번만 초로 바꿔요.
	 */
	public static Optional<Candidate> candidate(Long friendId, Collection<TimeRange> overlaps) {
		Duration total = Duration.ZERO;
		Instant firstStart = null;
		for (TimeRange overlap : overlaps) {
			total = total.plus(overlap.duration());
			if (firstStart == null || overlap.start().isBefore(firstStart)) {
				firstStart = overlap.start();
			}
		}
		long seconds = total.toSeconds();
		return seconds > 0 ? Optional.of(new Candidate(friendId, seconds, firstStart)) : Optional.empty();
	}

	public static Optional<Long> pick(List<Candidate> candidates) {
		return candidates.stream()
				.filter(candidate -> candidate.seconds() >= MINIMUM.toSeconds())
				.min(ORDER)
				.map(Candidate::friendId);
	}

	/**
	 * @param seconds    오늘 겹친 초
	 * @param firstStart 오늘 처음 겹치기 시작한 시각
	 */
	public record Candidate(Long friendId, long seconds, Instant firstStart) {
	}
}
