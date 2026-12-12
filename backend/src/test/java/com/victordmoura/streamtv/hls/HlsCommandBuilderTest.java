package com.victordmoura.streamtv.hls;

import java.nio.file.Path;
import java.util.List;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.TranscodeProperties;
import com.victordmoura.streamtv.media.AudioTrack;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import com.victordmoura.streamtv.media.ProcessExecutor;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HlsCommandBuilderTest {

	private final FfmpegProperties properties = new FfmpegProperties(
			"ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30
	);
	private final HlsCommandBuilder cpuBuilder = new HlsCommandBuilder(properties);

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

		List<String> cmd = cpuBuilder.buildCommand(
				Path.of("movie.mkv"), h264Dual, 1, Path.of("out")
		);

		assertThat(cmd).containsSubsequence("-map", "0:v:0", "-map", "0:a:1");
		assertThat(cmd).containsSubsequence("-c:v", "copy");
		assertThat(cmd).containsSubsequence("-c:a", "aac", "-ac", "2", "-ar", "48000", "-b:a", "192k");
		assertThat(cmd).contains("-sn", "-hls_playlist_type", "event");
		assertThat(cmd).doesNotContain("libx264");
		assertThat(cmd).doesNotContain("-readrate");
	}

	@Test
	void transcodesHevc10BitOnCpuWithThreadCapAndReadratePacing() {
		MediaProbeInfo hevc10Bit = new MediaProbeInfo(
				6000.0, 1920, 1080, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "eac3", "eng", null, 6, true)),
				List.of()
		);

		List<String> cmd = cpuBuilder.buildCommand(
				Path.of("hevc.mkv"), hevc10Bit, 0, Path.of("out")
		);

		assertThat(cmd).containsSubsequence("-readrate", "1.50", "-readrate_initial_burst", "16");
		assertThat(cmd).containsSubsequence("-c:v", "libx264", "-preset", "superfast", "-crf", "23");
		assertThat(cmd.stream().filter("-threads"::equals).count()).isEqualTo(2L);
		assertThat(cmd).containsSubsequence("-pix_fmt", "yuv420p");
		assertThat(cmd).containsSubsequence("-force_key_frames", "expr:gte(t,n_forced*4)");
		assertThat(cmd).containsSubsequence("-muxdelay", "0", "-muxpreload", "0");
	}

	@Test
	void transcodesWithNvencHardwareEncoderAndSeekOffsetsWhenAvailable() {
		TranscodeProperties transcodeProps = new TranscodeProperties("nvenc", 0, 2.0, 16);
		ProcessExecutor nvencOk = (command, timeout) ->
				new ProcessExecutor.ProcessResult(0, "", "", false, false);
		VideoEncoderDetector detector = new VideoEncoderDetector(properties, transcodeProps, nvencOk);
		HlsCommandBuilder gpuBuilder = new HlsCommandBuilder(properties, transcodeProps, detector);

		MediaProbeInfo hevc10Bit = new MediaProbeInfo(
				8301.4, 1920, 1040, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "aac", "myn", null, 6, true)),
				List.of()
		);

		List<String> cmd = gpuBuilder.buildCommand(
				Path.of("apocalypto.mkv"), hevc10Bit, 0, Path.of("out"), 1050, "ffmpeg.m3u8"
		);

		assertThat(cmd).containsSubsequence("-hwaccel", "auto");
		assertThat(cmd).containsSubsequence("-ss", "4200");
		assertThat(cmd).containsSubsequence("-c:v", "h264_nvenc", "-preset", "p4");
		assertThat(cmd).containsSubsequence("-forced-idr", "1", "-no-scenecut", "1");
		assertThat(cmd).containsSubsequence("-start_number", "1050", "-output_ts_offset", "4200");
		assertThat(cmd.getLast()).endsWith("ffmpeg.m3u8");
	}
}
