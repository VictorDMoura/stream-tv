package com.victordmoura.streamtv.media;

public class SubtitleNotFoundException extends RuntimeException {

	public SubtitleNotFoundException(String trackId) {
		super("Subtitle track not found: " + trackId);
	}
}
