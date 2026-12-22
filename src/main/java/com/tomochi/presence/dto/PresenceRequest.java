package com.tomochi.presence.dto;

import com.tomochi.presence.domain.PresenceStatus;
import com.tomochi.presence.domain.StatusIcon;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record PresenceRequest(
		@Schema(description = "지금 상태. OFFLINE은 보내지 않아요", example = "WORKING",
				allowableValues = {"WORKING", "RESTING", "AWAY"})
		@NotNull PresenceStatus status,

		@Schema(description = "고른 상태 아이콘. 없으면 null. 작업 중일 때만 친구에게 보여요", example = "STUDY", nullable = true)
		StatusIcon icon,

		@Schema(description = "마지막 키보드·마우스 입력 후 지난 초 (맥이 잠든 시간 포함). \"쉬는 중 · N분 전\"의 기준이에요. "
				+ "시각이 아니라 지난 초라서 맥의 시계가 틀려도 괜찮아요. 예전 앱은 보내지 않아요", example = "130", nullable = true)
		@PositiveOrZero Long idleSeconds
) {

	/** idleSeconds를 모르는 예전 앱과 같은 요청 */
	public PresenceRequest(PresenceStatus status, StatusIcon icon) {
		this(status, icon, null);
	}
}
