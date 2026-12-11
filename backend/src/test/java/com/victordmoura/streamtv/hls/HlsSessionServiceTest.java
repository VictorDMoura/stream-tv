package com.victordmoura.streamtv.hls;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.media.AudioTrack;
import com.victordmoura.streamtv.media.MediaAsset;
import com.victordmoura.streamtv.media.MediaItem;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HlsSessionServiceTest {

	@Test
	void startsSessionServesPlaylistAndSegmentAndStopsPreviousAudioTrack(@TempDir Path tempDir) throws Exception {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 5, 30
		);
		AtomicBoolean firstStopped = new AtomicBoolean(false);
		AtomicBoolean secondStopped = new AtomicBoolean(false);
		int[] counter = {0};

		HlsProcessLauncher fakeLauncher = command -> {
			Path playlistPath = Path.of(command.getLast());
			Path sessionDir = playlistPath.getParent();
			Files.writeString(
					playlistPath,
					"#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:4.0,\nseg_00000.ts\n",
					StandardCharsets.UTF_8
			);
			Files.write(sessionDir.resolve("seg_00000.ts"), new byte[] {1, 2, 3, 4});

			AtomicBoolean stopFlag = (counter[0]++ == 0) ? firstStopped : secondStopped;
			return new HlsProcessLauncher.HlsProcessHandle() {
				@Override
				public boolean isAlive() {
					return !stopFlag.get();
				}

				@Override
				public int exitCodeOrMinusOne() {
					return stopFlag.get() ? 0 : -1;
				}

				@Override
				public void stop() {
					stopFlag.set(true);
				}
			};
		};

		HlsSessionService service = new HlsSessionService(props, new HlsCommandBuilder(props), fakeLauncher);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo dualAudio = new MediaProbeInfo(
				120.0, 1920, 1080, "h264", "yuv420p",
				List.of(
						new AudioTrack(1, 0, "aac", "por", null, 6, true),
						new AudioTrack(2, 1, "aac", "eng", null, 6, false)
				),
				List.of()
		);

		Resource playlist0 = service.resolvePlaylist(asset, dualAudio, 0);
		assertThat(playlist0.getContentAsString(StandardCharsets.UTF_8)).contains("seg_00000.ts");

		Resource segment0 = service.resolveSegment(asset, 0, "seg_00000.ts");
		assertThat(segment0.getContentAsByteArray()).containsExactly(1, 2, 3, 4);

		service.resolvePlaylist(asset, dualAudio, 1);
		assertThat(firstStopped.get()).isTrue();
		assertThat(secondStopped.get()).isFalse();

		service.shutdownAllSessions();
		assertThat(secondStopped.get()).isTrue();
	}

	@Test
	void rejectsInvalidAudioIndexAndUnsafeSegmentNames(@TempDir Path tempDir) {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 5, 30
		);
		HlsSessionService service = new HlsSessionService(
				props,
				new HlsCommandBuilder(props),
				command -> {
					throw new AssertionError("Should not launch FFmpeg for invalid requests");
				}
		);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo singleAudio = new MediaProbeInfo(
				60.0, 1280, 720, "h264", "yuv420p",
				List.of(new AudioTrack(1, 0, "aac", "por", null, 2, true)),
				List.of()
		);

		assertThatThrownBy(() -> service.resolvePlaylist(asset, singleAudio, 2))
				.isInstanceOf(AudioTrackNotFoundException.class);
		assertThatThrownBy(() -> service.resolveSegment(asset, 0, "../secret.ts"))
				.isInstanceOf(HlsSegmentNotFoundException.class);
		assertThatThrownBy(() -> service.resolveSegment(asset, 0, "index.m3u8"))
				.isInstanceOf(HlsSegmentNotFoundException.class);
	}

	private MediaAsset sampleAsset(Path tempDir) {
		MediaItem item = new MediaItem(
				"vid-hls-1",
				"Sample Movie",
				"Sample.mkv",
				"video/x-matroska",
				4096L,
				"mkv",
				Instant.parse("2026-12-11T10:00:00Z")
		);
		return new MediaAsset(item, tempDir.resolve("Sample.mkv"));
	}
}
