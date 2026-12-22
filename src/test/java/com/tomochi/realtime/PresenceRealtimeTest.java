package com.tomochi.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.tomochi.auth.domain.OAuthProvider;
import com.tomochi.auth.service.OAuthLoginFacade;
import com.tomochi.auth.service.TokenService;
import com.tomochi.global.security.AuthUser;
import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.domain.StatusIcon;
import com.tomochi.presence.dto.PresenceRequest;
import com.tomochi.presence.service.PresenceService;
import com.tomochi.presence.service.PresenceStore;
import com.tomochi.realtime.RealtimeConnectionTest.Client;
import com.tomochi.support.TestcontainersConfiguration;
import com.tomochi.user.domain.PetKind;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PresenceRealtimeTest {

	@Value("${local.server.port}")
	int port;

	@Autowired PresenceService presenceService;
	@Autowired PresenceStore presenceStore;
	@Autowired RealtimeHandler realtimeHandler;
	@Autowired OAuthLoginFacade oauthLoginFacade;
	@Autowired TokenService tokenService;
	@Autowired JdbcTemplate jdbcTemplate;
	@Autowired JsonMapper jsonMapper;

	@Test
	void 친구의_상태가_바뀌면_바로_알리고_같은_하트비트로는_알리지_않는다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		Client minjiClient = connect(minji);
		AuthUser meOnMac = new AuthUser(me, "mac");

		presenceService.heartbeat(meOnMac, new PresenceRequest(PresenceStatus.WORKING, StatusIcon.CODE));

		JsonNode changed = minjiClient.next("presence.changed");
		assertThat(changed.get("type").asString()).isEqualTo("presence.changed");
		assertThat(changed.at("/data/friendId").asLong()).isEqualTo(me);
		assertThat(changed.at("/data/status").asString()).isEqualTo("WORKING");
		assertThat(changed.at("/data/icon").asString()).isEqualTo("CODE");

		// 작업 시작 알림(friend.workStarted)까지 받아 둬요.
		minjiClient.next("friend.workStarted");
		presenceService.heartbeat(meOnMac, new PresenceRequest(PresenceStatus.WORKING, StatusIcon.CODE));
		minjiClient.send("{\"type\": \"ping\", \"data\": {}}");
		assertThat(minjiClient.next().get("type").asString()).isEqualTo("pong");

		presenceService.heartbeat(meOnMac, new PresenceRequest(PresenceStatus.RESTING, null));
		assertThat(minjiClient.next("presence.changed").at("/data/status").asString()).isEqualTo("RESTING");
		minjiClient.close();
	}

	@Test
	void 나를_숨긴_친구에게는_알리지_않는다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		jdbcTemplate.update("INSERT INTO friend_setting (owner_id, friend_id, hidden, updated_at) VALUES (?, ?, TRUE, UTC_TIMESTAMP(6))",
				minji, me);
		Client minjiClient = connect(minji);

		presenceService.heartbeat(new AuthUser(me, "mac"), new PresenceRequest(PresenceStatus.WORKING, null));
		minjiClient.send("{\"type\": \"ping\", \"data\": {}}");

		assertThat(minjiClient.next().get("type").asString()).isEqualTo("pong");
		minjiClient.close();
	}

	@Test
	void 실시간_연결이_끊기면_바로_오프라인으로_알린다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		Client minjiClient = connect(minji);
		Client meClient = connect(me);

		meClient.send("{\"type\": \"presence.update\", \"data\": {\"status\": \"WORKING\"}}");
		assertThat(minjiClient.next("presence.changed").at("/data/status").asString()).isEqualTo("WORKING");

		meClient.close();

		assertThat(minjiClient.next("presence.changed").at("/data/status").asString()).isEqualTo("OFFLINE");
		minjiClient.close();
	}

	@Test
	void 오래_쉬던_친구가_오프라인이_되면_마지막으로_쓴_시각을_알린다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		Client minjiClient = connect(minji);
		Client meClient = connect(me);

		meClient.send("{\"type\": \"presence.update\", \"data\": {\"status\": \"AWAY\", \"idleSeconds\": 3600}}");
		String restingSince = minjiClient.next("presence.changed").at("/data/restingSince").asString();
		meClient.close();

		JsonNode offline = minjiClient.next("presence.changed");
		assertThat(offline.at("/data/status").asString()).isEqualTo("OFFLINE");
		assertThat(Instant.parse(offline.at("/data/lastSeenAt").asString())).isEqualTo(Instant.parse(restingSince));
		minjiClient.close();
	}

	@Test
	void 하트비트가_끊겨_만료되면_오프라인을_알린다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		// HTTP 하트비트만 보내다 꺼진 기기: 서버가 볼 연결 끊김이 없어요
		Instant lastHeartbeat = Instant.now().minusSeconds(100).truncatedTo(ChronoUnit.MILLIS);
		presenceStore.update(me, "mac", PresenceStatus.WORKING, null, lastHeartbeat);
		Client minjiClient = connect(minji);

		presenceService.expireStale();

		JsonNode offline = minjiClient.next("presence.changed");
		assertThat(offline.at("/data/friendId").asLong()).isEqualTo(me);
		assertThat(offline.at("/data/status").asString()).isEqualTo("OFFLINE");
		assertThat(Instant.parse(offline.at("/data/lastSeenAt").asString())).isEqualTo(lastHeartbeat);
		minjiClient.close();
	}

	@Test
	void 자리_비움에서_만료되면_마지막_입력_시각을_알린다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		Instant lastHeartbeat = Instant.now().minusSeconds(100).truncatedTo(ChronoUnit.MILLIS);
		Instant lastInput = lastHeartbeat.minusSeconds(3600);
		presenceStore.update(me, "mac", PresenceStatus.AWAY, null, lastInput, lastHeartbeat);
		Client minjiClient = connect(minji);

		presenceService.expireStale();

		JsonNode offline = minjiClient.next("presence.changed");
		assertThat(offline.at("/data/status").asString()).isEqualTo("OFFLINE");
		assertThat(Instant.parse(offline.at("/data/lastSeenAt").asString())).isEqualTo(lastInput);
		minjiClient.close();
	}

	@Test
	void 새_연결로_다시_붙은_뒤_옛_연결이_닫혀도_접속_상태가_남는다() throws Exception {
		Long me = newUser();
		Long minji = newUser();
		befriend(me, minji);
		Client minjiClient = connect(minji);
		String token = tokenService.issueForNewLogin(me, "맥북").accessToken();
		Set<String> others = Set.copyOf(serverSessionIds());
		Client old = connectWith(token);
		String oldId = serverSessionIds().stream().filter(id -> !others.contains(id)).findFirst().orElseThrow();
		Client fresh = connectWith(token);
		fresh.send("{\"type\": \"presence.update\", \"data\": {\"status\": \"WORKING\"}}");
		assertThat(minjiClient.next("presence.changed").at("/data/status").asString()).isEqualTo("WORKING");

		old.close();
		// 타이머 정리가 종료 처리의 마지막 단계라, 사라졌으면 상태 처리도 끝난 거예요.
		await().atMost(Duration.ofSeconds(5)).until(() -> !serverSessionIds().contains(oldId));
		assertThat(presenceStore.find(me, Instant.now()).status()).isEqualTo(PresenceStatus.WORKING);

		// 마지막 연결까지 닫히면 그때 오프라인
		fresh.close();
		assertThat(minjiClient.next("presence.changed").at("/data/status").asString()).isEqualTo("OFFLINE");
		minjiClient.close();
	}

	@SuppressWarnings("unchecked")
	private Set<String> serverSessionIds() {
		return ((Map<String, ?>) ReflectionTestUtils.getField(realtimeHandler, "timers")).keySet();
	}

	private Client connect(Long userId) throws Exception {
		return connectWith(tokenService.issueForNewLogin(userId, "맥북").accessToken());
	}

	private Client connectWith(String accessToken) throws Exception {
		Client client = new Client(jsonMapper);
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add("Authorization", "Bearer " + accessToken);
		client.session = new StandardWebSocketClient()
				.execute(client, headers, URI.create("ws://localhost:" + port + "/api/v1/ws"))
				.get(5, TimeUnit.SECONDS);
		client.awaitReady();
		return client;
	}

	private Long newUser() {
		return oauthLoginFacade.login(OAuthProvider.GITHUB, UUID.randomUUID().toString(), PetKind.CHOCO);
	}

	private void befriend(Long a, Long b) {
		jdbcTemplate.update("INSERT INTO friendship (user_low, user_high, created_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
				Math.min(a, b), Math.max(a, b));
	}
}
