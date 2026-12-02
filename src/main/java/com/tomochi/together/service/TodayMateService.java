package com.tomochi.together.service;

import com.tomochi.activity.domain.TimeRange;
import com.tomochi.activity.repository.ActivitySegmentReader;
import com.tomochi.friend.dto.FriendResponse;
import com.tomochi.friend.repository.FriendQuery;
import com.tomochi.friend.repository.FriendQuery.FriendRow;
import com.tomochi.together.domain.Overlap;
import com.tomochi.together.domain.TodayMate;
import com.tomochi.together.dto.TodayMateResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 오늘의 메이트. 나만 보는 값이라 친구 쪽 응답에는 어디에도 나오지 않아요.
 *
 * <p>오늘(내 시간대) 내 구간을 한 번 읽고, 숨기지 않은 친구마다 겹침을 즉석으로 계산해요 (친구는 20명까지).
 * 고른 친구 id만 5분 동안 Redis에 둬요. 그 사이 친구를 끊거나 숨기면 목록에서 빠지니 메이트도 바로 사라져요.
 */
@Service
@RequiredArgsConstructor
public class TodayMateService {

	static final Duration CACHE = Duration.ofMinutes(5);
	private static final String NONE = "0";

	private final FriendQuery friendQuery;
	private final ActivitySegmentReader segmentReader;
	private final TogetherQueryService togetherQueryService;
	private final StringRedisTemplate redisTemplate;
	private final Clock clock;

	public TodayMateResponse findTodayMate(Long ownerId) {
		ZoneId zone = togetherQueryService.zoneOf(ownerId);
		LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
		Map<Long, FriendRow> friends = friendQuery.findFriends(ownerId).stream()
				.filter(friend -> !friend.hidden())
				.collect(Collectors.toMap(FriendRow::id, Function.identity()));

		String key = "together:mate:" + ownerId + ":" + today;
		String cached = redisTemplate.opsForValue().get(key);
		Optional<Long> mateId;
		if (cached != null) {
			mateId = NONE.equals(cached) ? Optional.empty() : Optional.of(Long.parseLong(cached));
		} else {
			mateId = pick(ownerId, friends.keySet(), today, zone);
			redisTemplate.opsForValue().set(key, mateId.map(String::valueOf).orElse(NONE), CACHE);
		}
		FriendResponse mate = mateId.map(friends::get)
				.map(row -> new FriendResponse(row.id(), row.nickname(), row.petKind(), row.decoration()))
				.orElse(null);
		return new TodayMateResponse(mate);
	}

	private Optional<Long> pick(Long ownerId, Iterable<Long> friendIds, LocalDate today, ZoneId zone) {
		Instant dayStart = today.atStartOfDay(zone).toInstant();
		Instant dayEnd = today.plusDays(1).atStartOfDay(zone).toInstant();
		List<TimeRange> mine = segmentReader.findOverlapping(ownerId, dayStart, dayEnd);
		if (mine.isEmpty()) {
			return Optional.empty();
		}
		List<TodayMate.Candidate> candidates = new ArrayList<>();
		for (Long friendId : friendIds) {
			List<TimeRange> overlaps = new ArrayList<>();
			for (TimeRange overlap : Overlap.between(mine, segmentReader.findOverlapping(friendId, dayStart, dayEnd))) {
				TimeRange inDay = overlap.intersect(dayStart, dayEnd);
				if (inDay != null) {
					overlaps.add(inDay);
				}
			}
			TodayMate.candidate(friendId, overlaps).ifPresent(candidates::add);
		}
		return TodayMate.pick(candidates);
	}
}
