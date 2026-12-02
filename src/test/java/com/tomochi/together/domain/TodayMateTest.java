package com.tomochi.together.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.tomochi.activity.domain.TimeRange;
import com.tomochi.together.domain.TodayMate.Candidate;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TodayMateTest {

	@Test
	void 가장_오래_겹친_친구를_고른다() {
		assertThat(TodayMate.pick(List.of(c(1L, 40, "09:00"), c(2L, 90, "13:00"), c(3L, 60, "08:00"))))
				.contains(2L);
	}

	@Test
	void 삼십분_미만이면_아무도_고르지_않는다() {
		assertThat(TodayMate.pick(List.of(c(1L, 29, "09:00")))).isEmpty();
		assertThat(TodayMate.pick(List.of(c(1L, 30, "09:00")))).as("딱 30분은 메이트예요").contains(1L);
		assertThat(TodayMate.pick(List.of())).isEmpty();
	}

	@Test
	void 동점이면_먼저_겹치기_시작한_친구다() {
		assertThat(TodayMate.pick(List.of(c(1L, 60, "11:00"), c(2L, 60, "09:00")))).contains(2L);
		assertThat(TodayMate.pick(List.of(c(5L, 60, "09:00"), c(4L, 60, "09:00")))).as("그것도 같으면 id 순").contains(4L);
	}

	@Test
	void 겹친_구간을_더하고_가장_이른_시작을_기억한다() {
		Candidate candidate = TodayMate.candidate(7L, List.of(r("13:00", "13:20"), r("09:00", "09:30"))).orElseThrow();

		assertThat(candidate.seconds()).isEqualTo(50 * 60);
		assertThat(candidate.firstStart()).isEqualTo(t("09:00"));
		assertThat(TodayMate.candidate(7L, List.of())).isEmpty();
	}

	@Test
	void 소수_초는_다_더한_뒤에_버린다() {
		Instant start = t("09:00");
		Candidate candidate = TodayMate.candidate(7L, List.of(
				new TimeRange(start, start.plusMillis(899_900)),
				new TimeRange(start.plusSeconds(1000), start.plusSeconds(1000).plusMillis(900_100)))).orElseThrow();

		assertThat(candidate.seconds()).isEqualTo(30 * 60);
		assertThat(TodayMate.pick(List.of(candidate))).as("딱 30분이라 메이트예요").contains(7L);
	}

	private static Candidate c(Long friendId, int minutes, String firstStart) {
		return new Candidate(friendId, minutes * 60L, t(firstStart));
	}

	private static TimeRange r(String start, String end) {
		return new TimeRange(t(start), t(end));
	}

	private static Instant t(String time) {
		return Instant.parse("2026-12-02T" + time + ":00Z");
	}
}
