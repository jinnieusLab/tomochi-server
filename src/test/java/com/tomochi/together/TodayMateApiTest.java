package com.tomochi.together;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tomochi.activity.domain.TimeRange;
import com.tomochi.activity.repository.ActivitySegmentWriter;
import com.tomochi.auth.domain.OAuthProvider;
import com.tomochi.auth.service.OAuthLoginFacade;
import com.tomochi.auth.service.TokenService;
import com.tomochi.support.IntegrationTest;
import com.tomochi.user.domain.PetKind;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
@AutoConfigureMockMvc
class TodayMateApiTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	@Autowired MockMvc mockMvc;
	@Autowired JdbcTemplate jdbcTemplate;
	@Autowired ActivitySegmentWriter writer;
	@Autowired StringRedisTemplate redisTemplate;
	@Autowired OAuthLoginFacade oauthLoginFacade;
	@Autowired TokenService tokenService;

	private Long me;
	private Long minji;
	private Long seojun;
	private Instant dayStart;

	@BeforeEach
	void setUp() {
		me = newUser();
		minji = newUser();
		seojun = newUser();
		befriend(me, minji);
		befriend(me, seojun);
		dayStart = LocalDate.now(SEOUL).atStartOfDay(SEOUL).toInstant();
	}

	@Test
	void 오늘_가장_오래_겹친_친구가_메이트다() throws Exception {
		store(me, at(60), at(240));
		store(minji, at(60), at(120));
		store(seojun, at(150), at(240));

		mate(me).andExpect(status().isOk())
				.andExpect(jsonPath("$.mate.id").value(seojun))
				.andExpect(jsonPath("$.mate.petKind").value("CHOCO"))
				.andExpect(jsonPath("$.mate.minutes").doesNotExist());
	}

	@Test
	void 삼십분_이상_겹친_친구가_없으면_null이다() throws Exception {
		store(me, at(60), at(240));
		store(minji, at(60), at(80));

		mate(me).andExpect(status().isOk()).andExpect(jsonPath("$.mate").isEmpty());
	}

	@Test
	void 숨긴_친구는_메이트가_되지_않는다() throws Exception {
		store(me, at(60), at(240));
		store(minji, at(60), at(240));
		store(seojun, at(60), at(100));
		jdbcTemplate.update("INSERT INTO friend_setting (owner_id, friend_id, hidden, updated_at) VALUES (?, ?, TRUE, UTC_TIMESTAMP(6))", me, minji);

		mate(me).andExpect(jsonPath("$.mate.id").value(seojun));
	}

	@Test
	void 친구를_끊으면_캐시가_남아도_바로_사라진다() throws Exception {
		store(me, at(60), at(240));
		store(minji, at(60), at(240));
		mate(me).andExpect(jsonPath("$.mate.id").value(minji));

		jdbcTemplate.update("DELETE FROM friendship WHERE user_low = ? AND user_high = ?",
				Math.min(me, minji), Math.max(me, minji));

		mate(me).andExpect(jsonPath("$.mate").isEmpty());
	}

	private Instant at(int minutesAfterMidnight) {
		return dayStart.plusSeconds(minutesAfterMidnight * 60L);
	}

	private ResultActions mate(Long userId) throws Exception {
		return mockMvc.perform(get("/api/v1/me/today/mate").header("Authorization", bearer(userId)));
	}

	private void store(Long userId, Instant start, Instant end) {
		writer.upsert(userId, Map.of(UUID.randomUUID().toString(), new TimeRange(start, end)), Instant.now());
	}

	private String bearer(Long userId) {
		return "Bearer " + tokenService.issueForNewLogin(userId, "맥북").accessToken();
	}

	private Long newUser() {
		return oauthLoginFacade.login(OAuthProvider.GITHUB, UUID.randomUUID().toString(), PetKind.CHOCO);
	}

	private void befriend(Long a, Long b) {
		jdbcTemplate.update("INSERT INTO friendship (user_low, user_high, created_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
				Math.min(a, b), Math.max(a, b));
	}
}
