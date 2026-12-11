package com.victordmoura.streamtv.media;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class MediaControllerIntegrationTest {

	@TempDir
	static Path mediaRoot;

	@TempDir
	static Path cacheRoot;

	static byte[] sampleBytes;

	@Autowired
	WebApplicationContext webApplicationContext;

	@Autowired
	MediaCatalogService catalogService;

	@Autowired
	SubtitleService subtitleService;

	private MockMvc mockMvc;

	@BeforeAll
	static void createSampleVideo() throws Exception {
		sampleBytes = new byte[3000];
		for (int i = 0; i < sampleBytes.length; i++) {
			sampleBytes[i] = (byte) (i % 251);
		}
		Files.write(mediaRoot.resolve("Demo_Film.mp4"), sampleBytes);
		Files.writeString(
				mediaRoot.resolve("Demo_Film.pt-BR.srt"),
				"1\n00:00:01,000 --> 00:00:03,000\nLegenda de teste.\n",
				StandardCharsets.UTF_8
		);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.media.library-dirs", () -> mediaRoot.toAbsolutePath().toString());
		registry.add("streamtv.media.chunk-size-bytes", () -> "1024");
		registry.add("streamtv.ffmpeg.cache-dir", () -> cacheRoot.toAbsolutePath().toString());
		registry.add("streamtv.ffmpeg.ffprobe-path", () -> "non-existent-ffprobe-for-test");
	}

	@BeforeEach
	void setUpMockMvc() {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
	}

	@Test
	void listsMediaAndReturnsDetailsWithExternalSubtitles() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(mediaId))
				.andExpect(jsonPath("$[0].title").value("Demo Film"))
				.andExpect(jsonPath("$[0].contentType").value("video/mp4"))
				.andExpect(jsonPath("$[0].sizeBytes").value(3000));

		mockMvc.perform(get("/api/media/{id}", mediaId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fileName").value("Demo_Film.mp4"))
				.andExpect(jsonPath("$.subtitles[0].source").value("EXTERNAL"))
				.andExpect(jsonPath("$.subtitles[0].language").value("pt-BR"))
				.andExpect(jsonPath("$.subtitles[0].textBased").value(true));

		mockMvc.perform(get("/api/media/{id}", "missing-id"))
				.andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("MEDIA_NOT_FOUND"));
	}

	@Test
	void servesConvertedExternalSubtitleAsWebVtt() throws Exception {
		MediaAsset asset = catalogService.resolveAsset(catalogService.listMedia().getFirst().id());
		String trackId = subtitleService.listSubtitles(asset, MediaProbeInfo.empty()).getFirst().id();

		String mediaId = asset.item().id();
		MvcResult result = mockMvc.perform(get("/api/media/{id}/subtitles/{trackId}", mediaId, trackId))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith("text/vtt"))
				.andReturn();

		String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(body).startsWith("WEBVTT\n\n");
		assertThat(body).contains("00:00:01.000 --> 00:00:03.000\nLegenda de teste.");

		mockMvc.perform(get("/api/media/{id}/subtitles/{trackId}", asset.item().id(), "missing-sub"))
				.andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("SUBTITLE_NOT_FOUND"));
	}

	@Test
	void streamsFullFileWhenNoRangeHeaderPresent() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		MvcResult result = mockMvc.perform(get("/api/media/{id}/stream", mediaId))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
				.andExpect(content().contentType("video/mp4"))
				.andReturn();

		assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(sampleBytes);
	}

	@Test
	void streamsBoundedPartialContentForRangeRequest() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		MvcResult chunkResult = mockMvc.perform(get("/api/media/{id}/stream", mediaId)
						.header(HttpHeaders.RANGE, "bytes=0-2999"))
				.andExpect(status().isPartialContent())
				.andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
				.andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-1023/3000"))
				.andExpect(content().contentType("video/mp4"))
				.andReturn();

		assertThat(chunkResult.getResponse().getContentAsByteArray())
				.isEqualTo(Arrays.copyOfRange(sampleBytes, 0, 1024));

		MvcResult sliceResult = mockMvc.perform(get("/api/media/{id}/stream", mediaId)
						.header(HttpHeaders.RANGE, "bytes=100-109"))
				.andExpect(status().isPartialContent())
				.andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 100-109/3000"))
				.andReturn();

		assertThat(sliceResult.getResponse().getContentAsByteArray())
				.isEqualTo(Arrays.copyOfRange(sampleBytes, 100, 110));
	}

	@Test
	void returns416ForUnsatisfiableOrMalformedRange() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media/{id}/stream", mediaId)
						.header(HttpHeaders.RANGE, "bytes=5000-"))
				.andExpect(status().isRequestedRangeNotSatisfiable())
				.andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */3000"));

		mockMvc.perform(get("/api/media/{id}/stream", mediaId)
						.header(HttpHeaders.RANGE, "invalid-range"))
				.andExpect(status().isRequestedRangeNotSatisfiable())
				.andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */3000"));
	}
}
