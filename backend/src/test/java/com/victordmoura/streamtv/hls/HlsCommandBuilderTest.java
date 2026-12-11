package com.victordmoura.streamtv.hls;

import java.nio.file.Path;
import java.util.List;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.media.AudioTrack;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HlsCommandBuilderTest {

	private final FfmpegProperties properties = new FfmpegProperties(
			"ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30
	);
	private final HlsCommandBuilder builder = new HlsCommandBuilder(properties);

	@Test
	void remuxesH264VideoAndSelectsRequestedDualAudioTrack() {
		MediaProbeInfo h264Dual = new MediaProbeInfo(
				5600.0, 1920, 804, "h264", "yuv420p",
				List.of(
						new AudioTrack(1, 0, "aac", "por", null, 6, true),
						new AudioTrack(2, 1, "aac", "eng", null, 6, false)
				),
				List.of()
		);

		List<String> cmd = builder.buildCommand(
				Path.of("movie.mkv"), h264Dual, 1, Path.of("out")
		);

		assertThat(cmd).containsSubsequence("-map", "0:v:0", "-map", "0:a:1");
		assertThat(cmd).containsSubsequence("-c:v", "copy");
		assertThat(cmd).containsSubsequence("-c:a", "aac", "-ac", "2", "-ar", "48000", "-b:a", "192k");
		assertThat(cmd).contains("-sn", "-hls_playlist_type", "event");
		assertThat(cmd).doesNotContain("libx264");
	}

	@Test
	void transcodesHevc10BitVideoToWebOsCompatibleH264() {
		MediaProbeInfo hevc10Bit = new MediaProbeInfo(
				6000.0, 1920, 1080, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "eac3", "eng", null, 6, true)),
				List.of()
		);

		List<String> cmd = builder.buildCommand(
				Path.of("hevc.mkv"), hevc10Bit, 0, Path.of("out")
		);

		assertThat(cmd).containsSubsequence("-c:v", "libx264", "-preset", "veryfast", "-crf", "22");
		assertThat(cmd).containsSubsequence("-pix_fmt", "yuv420p");
		assertThat(cmd).containsSubsequence("-map", "0:a:0");
	}
}
