package com.tomochi.together.controller;

import com.tomochi.global.security.AuthUser;
import com.tomochi.global.security.CurrentUser;
import com.tomochi.together.dto.TodayMateResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "둘이 함께한 시간")
public interface TodayMateApi {

	@Operation(summary = "오늘의 메이트", description = """
			오늘(내 시간대) 나와 겹친 시간이 가장 긴 친구 한 명이에요. 숨긴 친구는 빼요.
			10분 이상 겹친 친구가 없으면 mate가 null이에요. 동점이면 먼저 겹치기 시작한 친구예요.
			나만 보는 값이고, 순위·겹친 시간 숫자는 주지 않아요. 5분마다 갱신돼요.""")
	@ApiResponse(responseCode = "200", description = "오늘의 메이트")
	TodayMateResponse todayMate(@CurrentUser AuthUser user);
}
