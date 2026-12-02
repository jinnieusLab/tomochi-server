package com.tomochi.friend.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record InviteCodeResponse(
		@Schema(description = "6자리 초대 코드. 헷갈리는 글자(0/O, 1/I/L)는 없어요", example = "K7QH2M")
		String inviteCode,

		@Schema(description = "친구에게 보낼 링크. 메신저에서도 눌리는 https 페이지가 토모찌를 열어 줘요 (`tomochi://invite/{코드}`)",
				example = "https://tomochi.dev/invite/K7QH2M")
		String inviteUrl
) {

	private static final String INVITE_URL_PREFIX = "https://tomochi.dev/invite/";

	public static InviteCodeResponse of(String inviteCode) {
		return new InviteCodeResponse(inviteCode, INVITE_URL_PREFIX + inviteCode);
	}
}
