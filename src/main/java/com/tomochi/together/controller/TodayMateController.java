package com.tomochi.together.controller;

import com.tomochi.global.security.AuthUser;
import com.tomochi.global.security.CurrentUser;
import com.tomochi.together.dto.TodayMateResponse;
import com.tomochi.together.service.TodayMateService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class TodayMateController implements TodayMateApi {

	private final TodayMateService todayMateService;

	@Override
	@GetMapping("/api/v1/me/today/mate")
	public TodayMateResponse todayMate(@CurrentUser AuthUser user) {
		return todayMateService.findTodayMate(user.userId());
	}
}
