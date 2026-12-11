package com.victordmoura.streamtv.media;

import java.util.List;

public record MediaProbeInfo(
		Double durationSeconds,
		Integer width,
		Integer height,
		String videoCodec,
		String pixelFormat,
		List<AudioTrack> audioTracks,
		List<SubtitleTrack> embeddedSubtitles
) {
	public MediaProbeInfo {
		audioTracks = audioTracks == null ? List.of() : List.copyOf(audioTracks);
		embeddedSubtitles = embeddedSubtitles == null ? List.of() : List.copyOf(embeddedSubtitles);
	}

	public static MediaProbeInfo empty() {
		return new MediaProbeInfo(null, null, null, null, null, List.of(), List.of());
	}
}
