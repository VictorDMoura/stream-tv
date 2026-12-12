package com.victordmoura.streamtv.media;

import java.time.Instant;
import java.util.List;

public record MediaDetails(
		String id,
		String title,
		String fileName,
		String folder,
		String contentType,
		long sizeBytes,
		String extension,
		Instant lastModified,
		Double durationSeconds,
		Integer width,
		Integer height,
		String videoCodec,
		String pixelFormat,
		List<AudioTrack> audioTracks,
		List<SubtitleTrack> subtitles
) {
	public MediaDetails {
		audioTracks = audioTracks == null ? List.of() : List.copyOf(audioTracks);
		subtitles = subtitles == null ? List.of() : List.copyOf(subtitles);
	}

	public static MediaDetails of(MediaItem item, MediaProbeInfo probe, List<SubtitleTrack> subtitles) {
		return new MediaDetails(
				item.id(),
				item.title(),
				item.fileName(),
				item.folder(),
				item.contentType(),
				item.sizeBytes(),
				item.extension(),
				item.lastModified(),
				probe.durationSeconds(),
				probe.width(),
				probe.height(),
				probe.videoCodec(),
				probe.pixelFormat(),
				probe.audioTracks(),
				subtitles
		);
	}
}
