package com.victordmoura.streamtv.hls;

public class HlsSeekSupersededException extends RuntimeException {

	public HlsSeekSupersededException(String segmentName) {
		super("HLS seek superseded before segment " + segmentName + " was ready");
	}
}
