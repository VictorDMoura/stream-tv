package com.victordmoura.streamtv.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class StaticWebIntegrationTest {

	@TempDir
	static Path tempRoot;

	static Path webDir;
	static Path mediaDir;

	@Autowired
	WebApplicationContext webApplicationContext;

	private MockMvc mockMvc;

	@BeforeAll
	static void createWebAssets() throws Exception {
		webDir = Files.createDirectories(tempRoot.resolve("pasta código web"));
		mediaDir = Files.createDirectories(tempRoot.resolve("media"));
		Files.writeString(
				webDir.resolve("index.html"),
				"<!doctype html><html><body><h1>Stream TV Static</h1></body></html>",
				StandardCharsets.UTF_8
		);
		Files.writeString(
				webDir.resolve("main.js"),
				"console.log('stream-tv');",
				StandardCharsets.UTF_8
		);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.web.static-dir", () -> webDir.toAbsolutePath().toString());
		registry.add("streamtv.media.library-dirs", () -> mediaDir.toAbsolutePath().toString());
	}

	@BeforeEach
	void setUp() {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
	}

	@Test
	void servesStaticAssetsAndSpaIndexWithoutHijackingApiRoutes() throws Exception {
		mockMvc.perform(get("/index.html"))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("no-cache")))
				.andExpect(content().string(containsString("Stream TV Static")));

		mockMvc.perform(get("/main.js"))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("immutable")))
				.andExpect(content().string(containsString("stream-tv")));

		mockMvc.perform(get("/catalog"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("Stream TV Static")));

		mockMvc.perform(get("/api/media"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("[]"));

		mockMvc.perform(get("/api/media/does-not-exist"))
				.andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("MEDIA_NOT_FOUND"));
	}
}
