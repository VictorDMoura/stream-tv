package com.victordmoura.streamtv.media;

import java.time.Instant;

public record MediaItem(
		String id,
		String title,
		String fileName,
		String contentType,
		long sizeBytes,
		String extension,
		Instant lastModified
) {
}
