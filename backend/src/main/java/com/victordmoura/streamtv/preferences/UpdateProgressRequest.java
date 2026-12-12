package com.victordmoura.streamtv.preferences;

import jakarta.validation.constraints.DecimalMin;

public record UpdateProgressRequest(
		@DecimalMin("0.0") double positionSeconds,
		@DecimalMin("0.0") double durationSeconds,
		Integer audioIndex,
		String subtitleId
) {
}
