package com.victordmoura.streamtv.media;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SrtToWebVttConverterTest {

	private final SrtToWebVttConverter converter = new SrtToWebVttConverter();

	@Test
	void convertsUtf8BomCrlfSrtIntoValidWebVtt() {
		String srt = "\uFEFF1\r\n"
				+ "00:00:01,500 --> 00:00:04,250\r\n"
				+ "Olá, mundo!\r\n"
				+ "Segunda linha.\r\n"
				+ "\r\n"
				+ "2\r\n"
				+ "00:01:02,000 --> 00:01:05,999\r\n"
				+ "Linha final.\r\n";

		String vtt = converter.convert(srt);

		assertThat(vtt).startsWith("WEBVTT\n\n");
		assertThat(vtt).contains("00:00:01.500 --> 00:00:04.250\nOlá, mundo!\nSegunda linha.");
		assertThat(vtt).contains("00:01:02.000 --> 00:01:05.999\nLinha final.");
		assertThat(vtt).doesNotContain("\uFEFF");
		assertThat(vtt).doesNotContain("\r");
	}
}
