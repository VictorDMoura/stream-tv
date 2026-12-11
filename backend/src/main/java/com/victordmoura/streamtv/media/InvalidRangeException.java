package com.victordmoura.streamtv.media;

public class InvalidRangeException extends RuntimeException {

	private final long contentLength;

	public InvalidRangeException(long contentLength, String message) {
		super(message);
		this.contentLength = contentLength;
	}

	public long getContentLength() {
		return contentLength;
	}
}
