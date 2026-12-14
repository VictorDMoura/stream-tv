package com.victordmoura.streamtv.hls;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

	@Test
	void servesFullVodManifestAndHandlesOnDemandSeekForTranscodedMedia(@TempDir Path tempDir) throws Exception {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 5, 30
		);
		List<List<String>> launchedCommands = new ArrayList<>();
		List<AtomicBoolean> stoppedFlags = new ArrayList<>();

		HlsProcessLauncher fakeLauncher = command -> {
			launchedCommands.add(command);
			Path playlistPath = Path.of(command.getLast());
			Path sessionDir = playlistPath.getParent();
			int startNumIdx = command.indexOf("-start_number");
			int startSegment = startNumIdx >= 0 ? Integer.parseInt(command.get(startNumIdx + 1)) : 0;
			String segName = String.format("seg_%05d.ts", startSegment);
			Files.write(sessionDir.resolve(segName), new byte[] {(byte) startSegment, 7, 8});

			AtomicBoolean stopped = new AtomicBoolean(false);
			stoppedFlags.add(stopped);
			return new HlsProcessLauncher.HlsProcessHandle() {
				@Override
				public boolean isAlive() {
					return !stopped.get();
				}

				@Override
				public int exitCodeOrMinusOne() {
					return stopped.get() ? 0 : -1;
				}

				@Override
				public void stop() {
					stopped.set(true);
				}
			};
		};

		HlsSessionService service = new HlsSessionService(props, new HlsCommandBuilder(props), fakeLauncher);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo hevcMovie = new MediaProbeInfo(
				120.5, 1920, 1040, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "aac", "myn", null, 6, true)),
				List.of()
		);

		Resource playlist = service.resolvePlaylist(asset, hevcMovie, 0);
		String m3u8 = playlist.getContentAsString(StandardCharsets.UTF_8);

		assertThat(m3u8).contains("#EXT-X-PLAYLIST-TYPE:VOD");
		assertThat(m3u8).contains("#EXT-X-ENDLIST");
		assertThat(m3u8).contains("seg_00000.ts");
		assertThat(m3u8).contains("seg_00030.ts");
		assertThat(launchedCommands).hasSize(1);

		// Seek straight to segment 20 (80 seconds)
		Resource seekSegment = service.resolveSegment(asset, hevcMovie, 0, "seg_00020.ts");
		assertThat(seekSegment.getContentAsByteArray()).containsExactly((byte) 20, 7, 8);
		assertThat(stoppedFlags.get(0).get()).isTrue();
		assertThat(launchedCommands).hasSize(2);
		assertThat(launchedCommands.get(1)).containsSubsequence("-ss", "80");
		assertThat(launchedCommands.get(1))
				.containsSubsequence("-start_number", "20", "-output_ts_offset", "80");

		// Out-of-bounds segment rejected
		assertThatThrownBy(() -> service.resolveSegment(asset, hevcMovie, 0, "seg_00099.ts"))
				.isInstanceOf(HlsSegmentNotFoundException.class);
	}

	@Test
	void resumesDirectlyAtTargetSegmentForVodAndWaitsForCoverageOnRemux(
			@TempDir Path tempDir
	) throws Exception {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 5, 30
		);
		List<List<String>> launched = new ArrayList<>();

		HlsProcessLauncher fakeLauncher = command -> {
			launched.add(command);
			Path playlistPath = Path.of(command.getLast());
			Path sessionDir = playlistPath.getParent();
			int startNumIdx = command.indexOf("-start_number");
			if (startNumIdx >= 0) {
				int startSeg = Integer.parseInt(command.get(startNumIdx + 1));
				String segFile = String.format("seg_%05d.ts", startSeg);
				Files.write(sessionDir.resolve(segFile), new byte[] {9, 9});
			}
			else {
				Files.writeString(
						playlistPath,
						"#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:8.0,\nseg_00000.ts\n"
								+ "#EXTINF:8.0,\nseg_00001.ts\n#EXT-X-ENDLIST\n",
						StandardCharsets.UTF_8
				);
			}
			return new HlsProcessLauncher.HlsProcessHandle() {
				@Override
				public boolean isAlive() {
					return false;
				}

				@Override
				public int exitCodeOrMinusOne() {
					return 0;
				}

				@Override
				public void stop() {
				}
			};
		};

		HlsSessionService service = new HlsSessionService(props, new HlsCommandBuilder(props), fakeLauncher);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo hevcMovie = new MediaProbeInfo(
				120.0, 1920, 1080, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "aac", "por", null, 6, true)),
				List.of()
		);

		// Synthetic VOD resume at 40s should start FFmpeg directly at segment 10 (not 0)
		service.resolvePlaylist(asset, hevcMovie, 0, 40.0);
		assertThat(launched).hasSize(1);
		assertThat(launched.getFirst()).containsSubsequence("-ss", "40");
		assertThat(launched.getFirst()).containsSubsequence("-start_number", "10");

		// Remuxed H.264 resume at 12s calculates total playlist duration accurately
		assertThat(HlsSessionService.playlistDurationSeconds(
				"#EXTINF:6.5,\nseg_00000.ts\n#EXTINF:6.5,\nseg_00001.ts\n"
		)).isEqualTo(13.0);

		MediaProbeInfo h264Movie = new MediaProbeInfo(
				16.0, 1920, 1080, "h264", "yuv420p",
				List.of(new AudioTrack(1, 0, "aac", "por", null, 2, true)),
				List.of()
		);
		Resource remuxPlaylist = service.resolvePlaylist(asset, h264Movie, 0, 12.0);
		assertThat(remuxPlaylist.getContentAsString(StandardCharsets.UTF_8)).contains("seg_00001.ts");
	}

	@Test
	void abortsSupersededSeekImmediatelyInsteadOfTimingOut(@TempDir Path tempDir) throws Exception {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 15, 30
		);
		CountDownLatch firstStarted = new CountDownLatch(1);
		List<AtomicBoolean> stoppedFlags = new ArrayList<>();

		HlsProcessLauncher fakeLauncher = command -> {
			Path playlistPath = Path.of(command.getLast());
			Path sessionDir = playlistPath.getParent();
			int startNumIdx = command.indexOf("-start_number");
			int startSegment = startNumIdx >= 0 ? Integer.parseInt(command.get(startNumIdx + 1)) : 0;
			AtomicBoolean stopped = new AtomicBoolean(false);
			stoppedFlags.add(stopped);
			if (startSegment == 60) {
				firstStarted.countDown();
			}
			else if (startSegment == 83) {
				Files.write(sessionDir.resolve("seg_00083.ts"), new byte[] {83, 1, 2});
			}
			return new HlsProcessLauncher.HlsProcessHandle() {
				@Override
				public boolean isAlive() {
					return !stopped.get();
				}

				@Override
				public int exitCodeOrMinusOne() {
					return stopped.get() ? 0 : -1;
				}

				@Override
				public void stop() {
					stopped.set(true);
				}
			};
		};

		HlsSessionService service = new HlsSessionService(props, new HlsCommandBuilder(props), fakeLauncher);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo hevcMovie = new MediaProbeInfo(
				5600.0, 3840, 2160, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "eac3", "por", null, 6, true)),
				List.of()
		);

		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			long startedAt = System.nanoTime();
			Future<?> firstSeek = pool.submit(
					() -> service.resolveSegment(asset, hevcMovie, 0, "seg_00060.ts")
			);

			assertThat(firstStarted.await(3, TimeUnit.SECONDS)).isTrue();
			Resource newSeek = service.resolveSegment(asset, hevcMovie, 0, "seg_00083.ts");
			assertThat(newSeek.getContentAsByteArray()).containsExactly(83, 1, 2);

			assertThatThrownBy(() -> firstSeek.get(3, TimeUnit.SECONDS))
					.hasCauseInstanceOf(HlsSeekSupersededException.class);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
			assertThat(elapsedMs).isLessThan(3000L);
			assertThat(stoppedFlags.getFirst().get()).isTrue();
		}
	}

	@Test
	void adoptsReplacementSessionWhenNewSeekStillCoversWaitedSegment(@TempDir Path tempDir) throws Exception {
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 10, 30
		);
		CountDownLatch firstStarted = new CountDownLatch(1);
		Path[] capturedDir = new Path[1];

		HlsProcessLauncher fakeLauncher = command -> {
			Path playlistPath = Path.of(command.getLast());
			Path sessionDir = playlistPath.getParent();
			capturedDir[0] = sessionDir;
			int startNumIdx = command.indexOf("-start_number");
			int startSegment = startNumIdx >= 0 ? Integer.parseInt(command.get(startNumIdx + 1)) : 0;
			AtomicBoolean stopped = new AtomicBoolean(false);
			if (startSegment == 85) {
				firstStarted.countDown();
			}
			else if (startSegment == 83) {
				Files.write(sessionDir.resolve("seg_00083.ts"), new byte[] {83});
			}
			return new HlsProcessLauncher.HlsProcessHandle() {
				@Override
				public boolean isAlive() {
					return !stopped.get();
				}

				@Override
				public int exitCodeOrMinusOne() {
					return stopped.get() ? 0 : -1;
				}

				@Override
				public void stop() {
					stopped.set(true);
				}
			};
		};

		HlsSessionService service = new HlsSessionService(props, new HlsCommandBuilder(props), fakeLauncher);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo hevcMovie = new MediaProbeInfo(
				5600.0, 3840, 2160, "hevc", "yuv420p10le",
				List.of(new AudioTrack(1, 0, "eac3", "por", null, 6, true)),
				List.of()
		);

		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			Future<Resource> seg85Future = pool.submit(
					() -> service.resolveSegment(asset, hevcMovie, 0, "seg_00085.ts")
			);
			assertThat(firstStarted.await(3, TimeUnit.SECONDS)).isTrue();

			Resource seg83 = service.resolveSegment(asset, hevcMovie, 0, "seg_00083.ts");
			assertThat(seg83.getContentAsByteArray()).containsExactly(83);

			Files.write(capturedDir[0].resolve("seg_00084.ts"), new byte[] {84});
			Files.write(capturedDir[0].resolve("seg_00085.ts"), new byte[] {85, 9});

			Resource seg85 = seg85Future.get(3, TimeUnit.SECONDS);
			assertThat(seg85.getContentAsByteArray()).containsExactly(85, 9);
		}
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
