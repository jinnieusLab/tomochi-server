package com.tomochi.presence.batch;

import com.tomochi.presence.service.PresenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 하트비트가 90초 넘게 끊긴 기기를 15초마다 찾아 친구에게 오프라인을 알려요. */
@Component
@RequiredArgsConstructor
public class PresenceExpiryJob {

	private final PresenceService presenceService;

	@Scheduled(fixedDelay = 15_000)
	public void run() {
		presenceService.expireStale();
	}
}
