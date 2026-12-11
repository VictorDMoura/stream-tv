package com.victordmoura.streamtv.media;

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

	static byte[] sampleBytes;

	@Autowired
	WebApplicationContext webApplicationContext;

	@Autowired
	MediaCatalogService catalogService;

	private MockMvc mockMvc;

	@BeforeAll
	static void createSampleVideo() throws Exception {
		sampleBytes = new byte[3000];
		for (int i = 0; i < sampleBytes.length; i++) {
			sampleBytes[i] = (byte) (i % 251);
		}
		Files.write(mediaRoot.resolve("Demo_Film.mp4"), sampleBytes);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.media.library-dirs", () -> mediaRoot.toAbsolutePath().toString());
		registry.add("streamtv.media.chunk-size-bytes", () -> "1024");
	}

	@BeforeEach
	void setUpMockMvc() {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
	}

	@Test
	void listsMediaAndReturnsDetails() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(mediaId))
				.andExpect(jsonPath("$[0].title").value("Demo Film"))
				.andExpect(jsonPath("$[0].contentType").value("video/mp4"))
				.andExpect(jsonPath("$[0].sizeBytes").value(3000));

		mockMvc.perform(get("/api/media/{id}", mediaId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fileName").value("Demo_Film.mp4"));

		mockMvc.perform(get("/api/media/{id}", "missing-id"))
				.andExpect(status().isNotFound());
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
