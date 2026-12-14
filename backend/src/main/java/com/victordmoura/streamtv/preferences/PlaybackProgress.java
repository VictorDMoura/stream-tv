package com.victordmoura.streamtv.preferences;

import java.time.Instant;

public record PlaybackProgress(
		String mediaId,
		double positionSeconds,
		double durationSeconds,
		Integer audioIndex,
		String subtitleId,
		Integer subtitleOffsetMs,
		boolean completed,
		Instant updatedAt
) {

	public PlaybackProgress {
		// Older state files predate subtitle sync; treat a missing offset as "in sync".
		subtitleOffsetMs = subtitleOffsetMs == null ? 0 : subtitleOffsetMs;
	}
}
