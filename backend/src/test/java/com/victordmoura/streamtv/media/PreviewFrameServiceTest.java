package com.victordmoura.streamtv.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.victordmoura.streamtv.config.FfmpegProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PreviewFrameServiceTest {

	@Test
	void extractsJpegFrameOnceAndServesCachedCopyOnSubsequentCalls(@TempDir Path tempDir) throws Exception {
		AtomicInteger calls = new AtomicInteger();
		ProcessExecutor fakeExecutor = (command, timeout) -> {
			calls.incrementAndGet();
			assertThat(command).contains("-frames:v", "1", "-vf", "scale=960:-2");
			Path outFile = Path.of(command.getLast());
			try {
				Files.write(outFile, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01});
			}
			catch (Exception ex) {
				throw new AssertionError(ex);
			}
			return new ProcessExecutor.ProcessResult(0, "", "", false, false);
		};

		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 20, 2
		);
		PreviewFrameService service = new PreviewFrameService(props, fakeExecutor);
		MediaAsset asset = sampleAsset(tempDir);
		MediaProbeInfo probe = new MediaProbeInfo(
				3600.0, 1920, 1080, "h264", "yuv420p", List.of(), List.of()
		);

		Resource first = service.resolvePreviewFrame(asset, probe);
		Resource second = service.resolvePreviewFrame(asset, probe);

		assertThat(calls.get()).isEqualTo(1);
		assertThat(first.getContentAsByteArray()).startsWith((byte) 0xFF, (byte) 0xD8);
		assertThat(second.getContentAsByteArray()).isEqualTo(first.getContentAsByteArray());
	}

	@Test
	void throwsPreviewUnavailableWhenFfmpegFails(@TempDir Path tempDir) {
		ProcessExecutor failingExecutor = (command, timeout) ->
				new ProcessExecutor.ProcessResult(1, "", "error", false, false);
		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 20, 2
		);
		PreviewFrameService service = new PreviewFrameService(props, failingExecutor);

		assertThatThrownBy(() -> service.resolvePreviewFrame(sampleAsset(tempDir), MediaProbeInfo.empty()))
				.isInstanceOf(PreviewFrameUnavailableException.class);
	}

	@Test
	void appliesToneMappingFilterWhenExtractingPreviewFromHdrMedia(@TempDir Path tempDir) throws Exception {
		ProcessExecutor fakeExecutor = (command, timeout) -> {
			int vfIdx = command.indexOf("-vf");
			assertThat(vfIdx).isPositive();
			assertThat(command.get(vfIdx + 1))
					.contains("zscale=w=960:h=-2")
					.contains("tonemap=tonemap=hable");
			Path outFile = Path.of(command.getLast());
			try {
				Files.write(outFile, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x02});
			}
			catch (Exception ex) {
				throw new AssertionError(ex);
			}
			return new ProcessExecutor.ProcessResult(0, "", "", false, false);
		};

		FfmpegProperties props = new FfmpegProperties(
				"ffmpeg", "ffprobe", tempDir.toString(), 15, 60, 4, 20, 2
		);
		PreviewFrameService service = new PreviewFrameService(props, fakeExecutor);
		MediaProbeInfo hdrProbe = new MediaProbeInfo(
				5629.0, 3832, 1600, "hevc", "yuv420p10le",
				"smpte2084", "bt2020", "bt2020nc", false, List.of(), List.of()
		);

		Resource frame = service.resolvePreviewFrame(sampleAsset(tempDir), hdrProbe);
		assertThat(frame.getContentAsByteArray()).startsWith((byte) 0xFF, (byte) 0xD8);
	}

	private MediaAsset sampleAsset(Path tempDir) {
		MediaItem item = new MediaItem(
				"prev-1",
				"Sample Film",
				"Sample.mkv",
				"",
				"video/x-matroska",
				2048L,
				"mkv",
				Instant.parse("2026-12-12T10:00:00Z")
		);
		return new MediaAsset(item, tempDir.resolve("Sample.mkv"));
	}
}
