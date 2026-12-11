package com.victordmoura.streamtv.media;

public record AudioTrack(
		int streamIndex,
		int audioIndex,
		String codec,
		String language,
		String title,
		Integer channels,
		boolean defaultTrack
) {
}
