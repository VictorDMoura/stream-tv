package com.victordmoura.streamtv.hls;

public enum VideoEncoder {
	NVENC("h264_nvenc", true),
	QSV("h264_qsv", true),
	AMF("h264_amf", true),
	VAAPI("h264_vaapi", true),
	LIBX264("libx264", false);

	private final String codecName;
	private final boolean hardwareAccelerated;

	VideoEncoder(String codecName, boolean hardwareAccelerated) {
		this.codecName = codecName;
		this.hardwareAccelerated = hardwareAccelerated;
	}

	public String codecName() {
		return codecName;
	}

	public boolean hardwareAccelerated() {
		return hardwareAccelerated;
	}
}
