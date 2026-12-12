package com.victordmoura.streamtv.monitoring;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class MonitoringControllerIntegrationTest {

	@TempDir
	static Path mediaRoot;

	@Autowired
	WebApplicationContext webApplicationContext;

	@Autowired
	StreamTelemetryFilter telemetryFilter;

	@Autowired
	MediaCatalogService catalogService;

	private MockMvc mockMvc;

	@BeforeAll
	static void createSampleMedia() throws Exception {
		byte[] sampleBytes = new byte[256];
		for (int i = 0; i < sampleBytes.length; i++) {
			sampleBytes[i] = (byte) (i % 127);
		}
		Files.write(mediaRoot.resolve("Sample.Movie.2026.mp4"), sampleBytes);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.media.library-dirs", () -> mediaRoot.toAbsolutePath().toString());
	}

	@BeforeEach
	void setUp() {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
				.addFilters(telemetryFilter)
				.build();
	}

	@Test
	void allowsLoopbackDashboardWithLiveClientActivityAndBlocksRemoteLanClients() throws Exception {
		String mediaId = catalogService.listMedia().getFirst().id();

		mockMvc.perform(get("/api/media/{id}/stream", mediaId)
						.header(HttpHeaders.RANGE, "bytes=0-63")
						.header(HttpHeaders.USER_AGENT, "Mozilla/5.0 (Web0S; Linux/SmartTV)")
						.with(req -> {
							req.setRemoteAddr("198.51.100.42");
							return req;
						}))
				.andExpect(status().isPartialContent());

		mockMvc.perform(get("/api/monitoring/dashboard")
						.with(req -> {
							req.setRemoteAddr("127.0.0.1");
							return req;
						}))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.server.pid").isNumber())
				.andExpect(jsonPath("$.network.streamRequests").value(greaterThanOrEqualTo(1)))
				.andExpect(jsonPath("$.network.totalBytesSent").value(greaterThanOrEqualTo(64)))
				.andExpect(jsonPath("$.activeClients[0].clientIp").value("198.51.100.42"))
				.andExpect(jsonPath("$.activeClients[0].deviceLabel").value("LG webOS TV"))
				.andExpect(jsonPath("$.activeClients[0].mediaTitle").value("Sample Movie 2026"))
				.andExpect(jsonPath("$.activeClients[0].mode").value("DIRECT"));

		mockMvc.perform(get("/api/monitoring/dashboard")
						.with(req -> {
							req.setRemoteAddr("198.51.100.42");
							return req;
						}))
				.andExpect(status().isForbidden())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("MONITORING_LOOPBACK_ONLY"));
	}
}
