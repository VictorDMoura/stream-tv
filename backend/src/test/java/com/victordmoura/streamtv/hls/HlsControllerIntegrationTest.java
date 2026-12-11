package com.victordmoura.streamtv.hls;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.victordmoura.streamtv.media.MediaCatalogService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class HlsControllerIntegrationTest {

	@TempDir
	static Path mediaRoot;

	@TempDir
	static Path cacheRoot;

	@Autowired
	WebApplicationContext webApplicationContext;

	@Autowired
	MediaCatalogService catalogService;

	@MockitoBean
	HlsProcessLauncher hlsProcessLauncher;

	private MockMvc mockMvc;

	@BeforeAll
	static void createMediaFile() throws Exception {
		Files.write(mediaRoot.resolve("Hls_Movie.mkv"), new byte[] {10, 20, 30, 40});
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.media.library-dirs", () -> mediaRoot.toAbsolutePath().toString());
		registry.add("streamtv.ffmpeg.cache-dir", () -> cacheRoot.toAbsolutePath().toString());
		registry.add("streamtv.ffmpeg.ffprobe-path", () -> "non-existent-ffprobe");
	}

	@BeforeEach
	void setUp() throws Exception {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
		when(hlsProcessLauncher.start(anyList())).thenAnswer(invocation -> {
			java.util.List<String> command = invocation.getArgument(0);
			Path playlist = Path.of(command.getLast());
			Path dir = playlist.getParent();
			Files.writeString(
					playlist,
					"#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:4.0,\nseg_00000.ts\n#EXT-X-ENDLIST\n",
					StandardCharsets.UTF_8
			);
			Files.write(dir.resolve("seg_00000.ts"), new byte[] {9, 8, 7});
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
		});
	}

	@Test
	void servesHlsPlaylistAndSegmentsWithInlineHeaders() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media/{id}/hls/0/index.m3u8", mediaId))
				.andExpect(status().isOk())
				.andExpect(content().contentType("application/vnd.apple.mpegurl"))
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline"))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("seg_00000.ts")));

		mockMvc.perform(get("/api/media/{id}/hls/0/seg_00000.ts", mediaId))
				.andExpect(status().isOk())
				.andExpect(content().contentType("video/mp2t"))
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline"))
				.andExpect(content().bytes(new byte[] {9, 8, 7}));
	}

	@Test
	void returnsProblemDetailsForInvalidAudioTrackAndUnsafeSegment() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media/{id}/hls/5/index.m3u8", mediaId))
				.andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("AUDIO_TRACK_NOT_FOUND"));

		mockMvc.perform(get("/api/media/{id}/hls/0/invalid.ts", mediaId))
				.andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("HLS_SEGMENT_NOT_FOUND"));
	}
}
