package com.tomochi.together.dto;

import com.tomochi.friend.dto.FriendResponse;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "오늘의 메이트. 겹친 시간 같은 숫자는 주지 않아요 (친구 프로필 잔디에서만 봐요)")
public record TodayMateResponse(
		@Schema(description = "오늘 나와 가장 오래 함께한 친구. 30분 넘게 겹친 친구가 없으면 null", nullable = true)
		FriendResponse mate
) {
}
