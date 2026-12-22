package com.tomochi.presence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tomochi.global.security.AuthUser;
import com.tomochi.presence.domain.Presence;
import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.dto.PresenceRequest;
import com.tomochi.presence.service.PresenceNotifier;
import com.tomochi.presence.service.PresenceService;
import com.tomochi.presence.service.PresenceStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 실제 Redis·MySQL로는 만들기 어려운 실패와 끼어들기 순서만 봐요. */
class PresenceServiceTest {

	private final Instant now = Instant.parse("2026-12-22T03:00:00Z");
	private final Presence working = new Presence(PresenceStatus.WORKING, null, now, null);
	private final PresenceStore store = mock(PresenceStore.class);
	private final PresenceNotifier notifier = mock(PresenceNotifier.class);
	private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
	private final PresenceService service =
			new PresenceService(store, notifier, jdbcTemplate, Clock.fixed(now, ZoneOffset.UTC));

	@Test
	void 마지막_접속_시각을_저장하지_못해도_상태_변화는_알린다() {
		when(store.find(1L, now)).thenReturn(Presence.OFFLINE, working);
		when(jdbcTemplate.update(anyString(), any(Object[].class))).thenThrow(new QueryTimeoutException("잠금 대기"));

		assertThatThrownBy(() -> service.heartbeat(new AuthUser(1L, "mac"), new PresenceRequest(PresenceStatus.WORKING, null)))
				.isInstanceOf(QueryTimeoutException.class);

		verify(notifier).notifyIfChanged(1L, Presence.OFFLINE, working);
	}

	@Test
	void 만료_한_건이_실패해도_나머지는_알린다() {
		when(store.claimExpired(now)).thenReturn(List.of(new PresenceStore.Expired(1L, now), new PresenceStore.Expired(2L, now)));
		when(store.find(any(), any())).thenReturn(Presence.OFFLINE);
		doThrow(new QueryTimeoutException("잠금 대기")).when(notifier).notifyCurrent(eq(1L), any(), any());

		service.expireStale();

		verify(notifier, times(1)).notifyCurrent(eq(2L), eq(Presence.OFFLINE), any());
	}

	@Test
	void 만료를_알리는_사이에_하트비트가_오면_바뀐_상태를_다시_알린다() {
		when(store.claimExpired(now)).thenReturn(List.of(new PresenceStore.Expired(1L, now)));
		when(store.find(1L, now)).thenReturn(Presence.OFFLINE, working);

		service.expireStale();

		InOrder order = inOrder(notifier);
		order.verify(notifier).notifyCurrent(eq(1L), eq(Presence.OFFLINE), any());
		order.verify(notifier).notifyCurrent(1L, working, null);
	}
}
