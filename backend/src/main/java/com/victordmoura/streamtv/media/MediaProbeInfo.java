package com.victordmoura.streamtv.media;

import java.util.List;
import java.util.Locale;

public record MediaProbeInfo(
		Double durationSeconds,
		Integer width,
		Integer height,
		String videoCodec,
		String pixelFormat,
		String colorTransfer,
		String colorPrimaries,
		String colorSpace,
		boolean dolbyVision,
		List<AudioTrack> audioTracks,
		List<SubtitleTrack> embeddedSubtitles
) {
	public MediaProbeInfo {
		audioTracks = audioTracks == null ? List.of() : List.copyOf(audioTracks);
		embeddedSubtitles = embeddedSubtitles == null ? List.of() : List.copyOf(embeddedSubtitles);
	}

	public MediaProbeInfo(
			Double durationSeconds,
			Integer width,
			Integer height,
			String videoCodec,
			String pixelFormat,
			List<AudioTrack> audioTracks,
			List<SubtitleTrack> embeddedSubtitles
	) {
		this(
				durationSeconds,
				width,
				height,
				videoCodec,
				pixelFormat,
				null,
				null,
				null,
				false,
				audioTracks,
				embeddedSubtitles
		);
	}

	public boolean isHdr() {
		if (dolbyVision) {
			return true;
		}
		if (colorTransfer != null) {
			String transfer = colorTransfer.toLowerCase(Locale.ROOT);
			if ("smpte2084".equals(transfer) || "arib-std-b67".equals(transfer)) {
				return true;
			}
		}
		if (colorPrimaries != null && "bt2020".equalsIgnoreCase(colorPrimaries)) {
			return true;
		}
		return colorSpace != null && colorSpace.toLowerCase(Locale.ROOT).startsWith("bt2020");
	}

	public static MediaProbeInfo empty() {
		return new MediaProbeInfo(
				null, null, null, null, null, null, null, null, false, List.of(), List.of()
		);
	}
}
