package com.victordmoura.streamtv.media;

import java.time.Instant;

public record MediaItem(
		String id,
		String title,
		String fileName,
		String folder,
		String contentType,
		long sizeBytes,
		String extension,
		Instant lastModified
) {
	public MediaItem {
		folder = folder == null ? "" : folder;
	}

	public MediaItem(
			String id,
			String title,
			String fileName,
			String contentType,
			long sizeBytes,
			String extension,
			Instant lastModified
	) {
		this(id, title, fileName, "", contentType, sizeBytes, extension, lastModified);
	}
}
