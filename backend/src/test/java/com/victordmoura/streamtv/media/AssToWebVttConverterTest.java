package com.victordmoura.streamtv.media;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AssToWebVttConverterTest {

	private final AssToWebVttConverter converter = new AssToWebVttConverter();

	@Test
	void stripsVectorDrawingsKaraokeBurstsAndDuplicatesWhileKeepingNormalDialogue() {
		String ass = """
				[Script Info]
				Title: Anime Test

				[Events]
				Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
				Dialogue: 0,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(100,50)}K
				Dialogue: 1,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(100,50)}K
				Dialogue: 0,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(120,50)}a
				Dialogue: 0,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(140,50)}g
				Dialogue: 0,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(160,50)}e
				Dialogue: 0,0:00:16.43,0:00:16.58,OP,,0,0,0,,{\\pos(180,50)}n
				Dialogue: 0,0:01:05.50,0:01:05.72,OP,,0,0,0,,{\\p1}m 21 21 b 6 -7 46 -7 29 21{\\p0}
				Dialogue: 0,0:01:05.50,0:01:05.72,OP,,0,0,0,,{\\p1}m 21 21 b 6 -7 46 -7 29 21{\\p0}S
				Dialogue: 0,0:05:05.28,0:05:08.58,Default,,0,0,0,,{\\b1}O palácio\\Ndiferente.{\\b0}
				Dialogue: 1,0:05:05.28,0:05:08.58,Default,,0,0,0,,{\\b1}O palácio\\Ndiferente.{\\b0}
				Dialogue: 0,0:05:10.00,0:05:11.20,Default,,0,0,0,,Sim!
				Dialogue: 0,0:06:00.00,0:06:00.04,Sign,,0,0,0,,Palácio Interno
				Dialogue: 0,0:06:00.04,0:06:00.08,Sign,,0,0,0,,Palácio Interno
				Dialogue: 0,0:06:00.08,0:06:02.00,Sign,,0,0,0,,Palácio Interno
				""";

		String vtt = converter.convert(ass);

		assertThat(vtt).startsWith("WEBVTT\n\n");
		assertThat(vtt).doesNotContain("m 21 21");
		assertThat(vtt).doesNotContain("00:00:16.430");
		assertThat(vtt).contains(
				"00:05:05.280 --> 00:05:08.580\n<b>O palácio\ndiferente.</b>"
		);
		// Exact duplicate dialogue layer collapsed to a single cue
		assertThat(vtt.split("O palácio", -1)).hasSize(2);
		// Short spoken dialogue preserved when not part of a karaoke burst
		assertThat(vtt).contains("00:05:10.000 --> 00:05:11.200\nSim!");
		// Frame-by-frame animated sign merged into a single cue
		assertThat(vtt).contains("00:06:00.000 --> 00:06:02.000\nPalácio Interno");
		assertThat(vtt.split("Palácio Interno", -1)).hasSize(2);
	}
}
