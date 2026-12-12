package com.victordmoura.streamtv.preferences;

import java.time.Instant;

public record PlaybackProgress(
		String mediaId,
		double positionSeconds,
		double durationSeconds,
		Integer audioIndex,
		String subtitleId,
		boolean completed,
		Instant updatedAt
) {
}
