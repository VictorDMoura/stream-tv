package com.victordmoura.streamtv.hls;

public class HlsSegmentNotFoundException extends RuntimeException {

	public HlsSegmentNotFoundException(String segmentName) {
		super("HLS segment not found: " + segmentName);
	}
}
