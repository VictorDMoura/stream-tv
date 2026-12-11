package com.victordmoura.streamtv.media;

public record SubtitleTrack(
		String id,
		SubtitleSource source,
		Integer streamIndex,
		String codec,
		String language,
		String label,
		boolean textBased,
		boolean defaultTrack
) {
}
