package com.victordmoura.streamtv.preferences;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record UpdateProgressRequest(
		@DecimalMin("0.0") double positionSeconds,
		@DecimalMin("0.0") double durationSeconds,
		Integer audioIndex,
		String subtitleId,
		@Min(-UpdateProgressRequest.MAX_SUBTITLE_OFFSET_MS)
		@Max(UpdateProgressRequest.MAX_SUBTITLE_OFFSET_MS)
		Integer subtitleOffsetMs
) {

	public static final int MAX_SUBTITLE_OFFSET_MS = 30_000;

	public UpdateProgressRequest(
			double positionSeconds,
			double durationSeconds,
			Integer audioIndex,
			String subtitleId
	) {
		this(positionSeconds, durationSeconds, audioIndex, subtitleId, 0);
	}
}
