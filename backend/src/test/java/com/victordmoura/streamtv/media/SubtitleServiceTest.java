package com.victordmoura.streamtv.media;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.MediaProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubtitleServiceTest {

	@Test
	void discoversExternalSubtitlesAndConvertsSrtToCachedWebVtt(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path cache = Files.createDirectory(tempDir.resolve("cache"));
		Path video = Files.writeString(library.resolve("Matrix.mp4"), "video");
		Files.writeString(
				library.resolve("Matrix.pt-BR.srt"),
				"1\n00:00:01,000 --> 00:00:03,500\nBem-vindo à Matrix.\n",
				StandardCharsets.UTF_8
		);
		Files.writeString(
				library.resolve("OtherMovie.pt-BR.srt"),
				"1\n00:00:01,000 --> 00:00:02,000\nIgnore\n"
		);

		SubtitleService service = createService(library, cache, (cmd, timeout) ->
				new ProcessExecutor.ProcessResult(0, "", "", false, false)
		);
		MediaAsset asset = assetFor(video.toRealPath());

		List<SubtitleTrack> tracks = service.listSubtitles(asset, MediaProbeInfo.empty());
		assertThat(tracks).hasSize(1);
		assertThat(tracks.getFirst().source()).isEqualTo(SubtitleSource.EXTERNAL);
		assertThat(tracks.getFirst().language()).isEqualTo("pt-BR");

		Resource vtt = service.resolveWebVtt(asset, MediaProbeInfo.empty(), tracks.getFirst().id());
		String content = vtt.getContentAsString(StandardCharsets.UTF_8);
		assertThat(content).startsWith("WEBVTT\n\n");
		assertThat(content).contains("00:00:01.000 --> 00:00:03.500\nBem-vindo à Matrix.");
	}

	@Test
	void supportsHyphenSeparatedAndWindows1252EncodedExternalSrt(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path cache = Files.createDirectory(tempDir.resolve("cache"));
		Path video = Files.writeString(library.resolve("NeoNoir.mkv"), "video");
		String latin1Srt = "1\r\n00:00:02,000 --> 00:00:05,000\r\nVocê vê tudo — ação!\r\n";
		Files.write(
				library.resolve("NeoNoir-pt-BR.srt"),
				latin1Srt.getBytes(java.nio.charset.Charset.forName("windows-1252"))
		);

		SubtitleService service = createService(library, cache, (cmd, timeout) ->
				new ProcessExecutor.ProcessResult(0, "", "", false, false)
		);
		MediaAsset asset = assetFor(video.toRealPath());

		List<SubtitleTrack> tracks = service.listSubtitles(asset, MediaProbeInfo.empty());
		assertThat(tracks).hasSize(1);
		assertThat(tracks.getFirst().language()).isEqualTo("pt-BR");
		assertThat(tracks.getFirst().label()).isEqualTo("PT-BR (SRT)");

		Resource vtt = service.resolveWebVtt(asset, MediaProbeInfo.empty(), tracks.getFirst().id());
		String content = vtt.getContentAsString(StandardCharsets.UTF_8);
		assertThat(content).startsWith("WEBVTT\n\n");
		assertThat(content).contains("Você vê tudo — ação!");
	}

	@Test
	void extractsEmbeddedTextSubtitleOnceAndRejectsBitmapSubtitles(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path cache = Files.createDirectory(tempDir.resolve("cache"));
		Path video = Files.writeString(library.resolve("Film.mkv"), "mkv");
		AtomicInteger ffmpegCalls = new AtomicInteger();

		ProcessExecutor fakeFfmpeg = (command, timeout) -> {
			ffmpegCalls.incrementAndGet();
			assertThat(command).startsWith("ffmpeg", "-v", "error", "-y", "-i");
			assertThat(command).contains("-map", "0:4", "-f", "webvtt");
			Path output = Path.of(command.getLast());
			try {
				Files.writeString(output, "WEBVTT\n\n00:00:02.000 --> 00:00:04.000\nExtraída.\n");
				return new ProcessExecutor.ProcessResult(0, "", "", false, false);
			}
			catch (Exception ex) {
				return new ProcessExecutor.ProcessResult(1, "", ex.getMessage(), false, false);
			}
		};

		SubtitleService service = createService(library, cache, fakeFfmpeg);
		MediaAsset asset = assetFor(video.toRealPath());
		SubtitleTrack textSub = new SubtitleTrack(
				"emb-0", SubtitleSource.EMBEDDED, 4, "subrip", "por", "Português", true, true
		);
		SubtitleTrack pgsSub = new SubtitleTrack(
				"emb-1", SubtitleSource.EMBEDDED, 5, "hdmv_pgs_subtitle",
				"eng", "ENG [imagem]", false, false
		);
		MediaProbeInfo probe = new MediaProbeInfo(120.0, 1920, 1080, "h264", "yuv420p", List.of(), List.of(
				textSub, pgsSub
		));

		Resource first = service.resolveWebVtt(asset, probe, "emb-0");
		Resource second = service.resolveWebVtt(asset, probe, "emb-0");

		assertThat(ffmpegCalls.get()).isEqualTo(1);
		assertThat(first.getContentAsString(StandardCharsets.UTF_8)).contains("Extraída.");
		assertThat(second.getContentAsString(StandardCharsets.UTF_8)).contains("Extraída.");

		assertThatThrownBy(() -> service.resolveWebVtt(asset, probe, "emb-1"))
				.isInstanceOf(SubtitleUnavailableException.class);
		assertThatThrownBy(() -> service.resolveWebVtt(asset, probe, "../escape"))
				.isInstanceOf(SubtitleNotFoundException.class);
	}

	@Test
	void sanitizesEmbeddedAssSubtitleInsteadOfDumpingRawDrawings(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path cache = Files.createDirectory(tempDir.resolve("cache"));
		Path video = Files.writeString(library.resolve("Anime.mkv"), "mkv");

		ProcessExecutor fakeFfmpeg = (command, timeout) -> {
			assertThat(command).contains("-map", "0:3", "-f", "ass");
			Path output = Path.of(command.getLast());
			String sampleAss = """
					[Events]
					Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
					Dialogue: 0,0:00:01.00,0:00:02.00,FX,,0,0,0,,{\\p1}m 0 0 l 10 10 20 0{\\p0}
					Dialogue: 0,0:00:05.00,0:00:08.00,Default,,0,0,0,,Olá, Maomao!
					""";
			try {
				Files.writeString(output, sampleAss, StandardCharsets.UTF_8);
				return new ProcessExecutor.ProcessResult(0, "", "", false, false);
			}
			catch (Exception ex) {
				return new ProcessExecutor.ProcessResult(1, "", ex.getMessage(), false, false);
			}
		};

		SubtitleService service = createService(library, cache, fakeFfmpeg);
		MediaAsset asset = assetFor(video.toRealPath());
		SubtitleTrack assTrack = new SubtitleTrack(
				"emb-0", SubtitleSource.EMBEDDED, 3, "ass", "por", "PT-BR [Fansub]", true, true
		);
		MediaProbeInfo probe = new MediaProbeInfo(
				1372.0, 1920, 1080, "hevc", "yuv420p10le", List.of(), List.of(assTrack)
		);

		Resource vtt = service.resolveWebVtt(asset, probe, "emb-0");
		String content = vtt.getContentAsString(StandardCharsets.UTF_8);
		assertThat(content).startsWith("WEBVTT\n\n");
		assertThat(content).doesNotContain("m 0 0");
		assertThat(content).contains("00:00:05.000 --> 00:00:08.000\nOlá, Maomao!");
	}

	private SubtitleService createService(Path library, Path cache, ProcessExecutor executor) {
		MediaProperties mediaProps = new MediaProperties(
				List.of(library.toString()), 1024, Set.of("mp4", "mkv")
		);
		FfmpegProperties ffmpegProps = new FfmpegProperties(
				"ffmpeg", "ffprobe", cache.toString(), 15, 60, 4, 20, 30
		);
		return new SubtitleService(
				mediaProps,
				ffmpegProps,
				new PathSecurityValidator(),
				executor,
				new SrtToWebVttConverter()
		);
	}

	private MediaAsset assetFor(Path realFile) {
		MediaItem item = new MediaItem(
				"vid-123",
				"Film",
				realFile.getFileName().toString(),
				"video/mp4",
				10L,
				"mp4",
				Instant.parse("2026-12-11T10:00:00Z")
		);
		return new MediaAsset(item, realFile);
	}
}
