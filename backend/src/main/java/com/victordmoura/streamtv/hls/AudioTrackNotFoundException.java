package com.victordmoura.streamtv.hls;

public class AudioTrackNotFoundException extends RuntimeException {

	public AudioTrackNotFoundException(int audioIndex) {
		super("Audio track index not found: " + audioIndex);
	}
}
