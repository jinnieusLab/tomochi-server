package com.tomochi.presence;

import static org.assertj.core.api.Assertions.assertThat;

import com.tomochi.presence.domain.Presence;
import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.domain.StatusIcon;
import com.tomochi.presence.service.PresenceStore;
import com.tomochi.support.IntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

@IntegrationTest
class PresenceStoreTest {

	@Autowired PresenceStore store;
	@Autowired StringRedisTemplate redisTemplate;

	private final Long userId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
	private final Instant t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS);

	@Test
	void 작업_중으로_바뀐_순간을_기억하고_계속_작업_중이면_그대로다() {
		assertThat(store.update(userId, "mac", PresenceStatus.WORKING, StatusIcon.STUDY, t0)).isEqualTo(t0);
		assertThat(store.update(userId, "mac", PresenceStatus.WORKING, StatusIcon.CODE, t0.plusSeconds(30))).isEqualTo(t0);

		Presence presence = store.find(userId, t0.plusSeconds(30));
		assertThat(presence.status()).isEqualTo(PresenceStatus.WORKING);
		assertThat(presence.workingSince()).isEqualTo(t0);
		assertThat(presence.icon()).isEqualTo(StatusIcon.CODE);
	}

	@Test
	void 쉬었다가_다시_작업하면_시작_시각이_새로_정해진다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		assertThat(store.update(userId, "mac", PresenceStatus.RESTING, null, t0.plusSeconds(120))).isNull();

		Instant again = t0.plusSeconds(300);
		assertThat(store.update(userId, "mac", PresenceStatus.WORKING, null, again)).isEqualTo(again);
	}

	@Test
	void 작업을_멈춘_순간을_쉬기_시작으로_기억하고_계속_쉬면_그대로다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		Instant rest = t0.plusSeconds(120);
		store.update(userId, "mac", PresenceStatus.RESTING, null, rest);
		store.update(userId, "mac", PresenceStatus.RESTING, null, rest.plusSeconds(30));
		// 쉬는 중 → 자리 비움도 화면에선 같은 "쉬는 중"이라 이어 써요
		store.update(userId, "mac", PresenceStatus.AWAY, null, rest.plusSeconds(900));

		Presence presence = store.find(userId, rest.plusSeconds(900));
		assertThat(presence.status()).isEqualTo(PresenceStatus.AWAY);
		assertThat(presence.restingSince()).isEqualTo(rest);
		assertThat(presence.workingSince()).isNull();
	}

	@Test
	void 다시_작업하면_쉬기_시작은_사라지고_다음에_쉬면_새로_정해진다() {
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0);
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0.plusSeconds(60));
		assertThat(store.find(userId, t0.plusSeconds(60)).restingSince()).isNull();

		Instant again = t0.plusSeconds(600);
		store.update(userId, "mac", PresenceStatus.RESTING, null, again);
		assertThat(store.find(userId, again).restingSince()).isEqualTo(again);
	}

	@Test
	void 예전_형식의_값도_읽는다() {
		redisTemplate.opsForHash().put("presence:" + userId, "mac", "RESTING||" + "|" + t0.toEpochMilli());

		Presence presence = store.find(userId, t0);
		assertThat(presence.status()).isEqualTo(PresenceStatus.RESTING);
		assertThat(presence.restingSince()).isNull();

		// 다음 하트비트부터는 쉬기 시작이 생겨요
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0.plusSeconds(30));
		assertThat(store.find(userId, t0.plusSeconds(30)).restingSince()).isEqualTo(t0.plusSeconds(30));
	}

	@Test
	void 연결이_끊겼다_다시_붙어도_쉬기_시작_시각을_이어_쓴다() {
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0);
		store.remove(userId, "mac");
		assertThat(store.find(userId, t0.plusSeconds(30))).isEqualTo(Presence.OFFLINE);

		store.update(userId, "mac", PresenceStatus.AWAY, null, t0.plusSeconds(120));
		assertThat(store.find(userId, t0.plusSeconds(120)).restingSince()).isEqualTo(t0);
	}

	@Test
	void 작업하다_끊기고_쉬는_중으로_다시_붙으면_쉬기_시작은_새로_정해진다() {
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0);
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0.plusSeconds(60));
		store.remove(userId, "mac");

		Instant back = t0.plusSeconds(120);
		store.update(userId, "mac", PresenceStatus.RESTING, null, back);
		assertThat(store.find(userId, back).restingSince()).isEqualTo(back);
	}

	@Test
	void 쉬기_시작_시각은_24시간_남고_작업하면_지워진다() {
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0);
		assertThat(redisTemplate.getExpire("presence:rest:" + userId + ":mac")).isBetween(86_390L, 86_400L);

		store.update(userId, "mac", PresenceStatus.WORKING, null, t0.plusSeconds(60));
		assertThat(redisTemplate.hasKey("presence:rest:" + userId + ":mac")).isFalse();
	}

	@Test
	void 마지막_입력_시각을_알면_그때부터_쉰_것으로_보고_조금_흔들려도_그대로다() {
		Instant lastInput = t0.minusSeconds(120);
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0.minusSeconds(600));
		store.update(userId, "mac", PresenceStatus.RESTING, null, lastInput, t0);
		store.update(userId, "mac", PresenceStatus.RESTING, null, lastInput.plusSeconds(1), t0.plusSeconds(30));

		assertThat(store.find(userId, t0.plusSeconds(30)).restingSince()).isEqualTo(lastInput);
	}

	@Test
	void 기억하던_쉬기_시작보다_앱이_알려_준_마지막_입력이_먼저다() {
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0);
		store.remove(userId, "mac");

		Instant lastInput = t0.plusSeconds(3000);
		Instant back = t0.plusSeconds(3600);
		store.update(userId, "mac", PresenceStatus.RESTING, null, lastInput, back);
		assertThat(store.find(userId, back).restingSince()).isEqualTo(lastInput);
	}

	@Test
	void 만료된_기기는_한_번만_꺼내고_하트비트가_이어지면_꺼내지_않는다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0.plusSeconds(30));
		assertThat(claimMine(t0.plusSeconds(91))).isEmpty();

		assertThat(claimMine(t0.plusSeconds(121))).containsExactly(new PresenceStore.Expired(userId, t0.plusSeconds(30)));
		assertThat(claimMine(t0.plusSeconds(121))).isEmpty();
	}

	@Test
	void 쉬다가_만료되면_쉬기_시작이_마지막으로_쓴_시각이다() {
		store.update(userId, "mac", PresenceStatus.AWAY, null, t0.minusSeconds(3600), t0);

		assertThat(claimMine(t0.plusSeconds(91))).containsExactly(new PresenceStore.Expired(userId, t0.minusSeconds(3600)));
	}

	@Test
	void 연결이_끊겨_지운_기기는_만료로_꺼내지_않는다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		store.remove(userId, "mac");

		assertThat(claimMine(t0.plusSeconds(91))).isEmpty();
	}

	/** 다른 테스트가 남긴 기기는 빼고 봐요 */
	private List<PresenceStore.Expired> claimMine(Instant now) {
		return store.claimExpired(now).stream().filter(expired -> expired.userId().equals(userId)).toList();
	}

	@Test
	void 연결이_끊겼다_다시_붙어도_작업_시작_시각을_이어_쓴다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		store.remove(userId, "mac");
		assertThat(store.find(userId, t0.plusSeconds(30))).isEqualTo(Presence.OFFLINE);

		assertThat(store.update(userId, "mac", PresenceStatus.WORKING, null, t0.plusSeconds(60))).isEqualTo(t0);
		assertThat(store.find(userId, t0.plusSeconds(60)).workingSince()).isEqualTo(t0);
	}

	@Test
	void 다시_붙은_뒤_쉬었다가_작업하면_새로_센다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);
		store.remove(userId, "mac");
		store.update(userId, "mac", PresenceStatus.RESTING, null, t0.plusSeconds(60));
		store.remove(userId, "mac");

		Instant again = t0.plusSeconds(120);
		assertThat(store.update(userId, "mac", PresenceStatus.WORKING, null, again)).isEqualTo(again);
	}

	@Test
	void 작업_시작_시각은_다른_기기와_섞이지_않는다() {
		store.update(userId, "macbook", PresenceStatus.WORKING, null, t0);
		store.remove(userId, "macbook");

		Instant later = t0.plusSeconds(60);
		assertThat(store.update(userId, "imac", PresenceStatus.WORKING, null, later)).isEqualTo(later);
	}

	@Test
	void 작업_시작_시각은_5분_남는다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);

		Long ttl = redisTemplate.getExpire("presence:since:" + userId + ":mac");
		assertThat(ttl).isBetween(290L, 300L);
	}

	@Test
	void 기기가_여러_대면_하나라도_작업_중이면_작업_중이다() {
		store.update(userId, "macbook", PresenceStatus.RESTING, null, t0);
		store.update(userId, "imac", PresenceStatus.WORKING, StatusIcon.DESIGN, t0);

		assertThat(store.find(userId, t0).status()).isEqualTo(PresenceStatus.WORKING);
	}

	@Test
	void 기기마다_90초_TTL이_걸린다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);

		List<Long> ttl = redisTemplate.execute((org.springframework.data.redis.core.RedisCallback<List<Long>>) connection ->
				connection.hashCommands().hTtl(("presence:" + userId).getBytes(), "mac".getBytes()));
		assertThat(ttl).hasSize(1);
		assertThat(ttl.getFirst()).isBetween(80L, 90L);
	}

	@Test
	void 하트비트가_90초_넘게_끊긴_기기는_오프라인이다() {
		store.update(userId, "mac", PresenceStatus.WORKING, null, t0);

		assertThat(store.find(userId, t0.plusSeconds(91)).status()).isEqualTo(PresenceStatus.OFFLINE);
	}

	@Test
	void 여러_사람을_한_번에_읽고_없는_사람은_오프라인이다() {
		Long other = userId + 1;
		store.update(userId, "mac", PresenceStatus.AWAY, null, t0);

		Map<Long, Presence> presences = store.findAll(List.of(userId, other), t0);

		assertThat(presences.get(userId).status()).isEqualTo(PresenceStatus.AWAY);
		assertThat(presences.get(other)).isEqualTo(Presence.OFFLINE);
	}

	@Test
	void 한_사람_읽기는_없는_사람이면_오프라인이다() {
		assertThat(store.find(userId, t0)).isEqualTo(Presence.OFFLINE);
	}

	@Test
	void 한_사람_읽기와_여러_사람_읽기는_같은_결과를_준다() {
		store.update(userId, "macbook", PresenceStatus.RESTING, null, t0);
		store.update(userId, "imac", PresenceStatus.WORKING, StatusIcon.DESIGN, t0.plusSeconds(10));
		store.update(userId, "old", PresenceStatus.WORKING, StatusIcon.CODE, t0.minusSeconds(100));
		Instant now = t0.plusSeconds(20);

		assertThat(store.find(userId, now)).isEqualTo(store.findAll(List.of(userId), now).get(userId));
	}
}
