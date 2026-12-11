package com.victordmoura.streamtv.media;

public class MediaNotFoundException extends RuntimeException {

	public MediaNotFoundException(String id) {
		super("Media item not found: " + id);
	}
}
