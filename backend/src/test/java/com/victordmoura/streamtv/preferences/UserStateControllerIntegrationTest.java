package com.victordmoura.streamtv.preferences;

import java.nio.file.Path;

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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class UserStateControllerIntegrationTest {

	@TempDir
	static Path dataDir;

	@Autowired
	WebApplicationContext webApplicationContext;

	private MockMvc mockMvc;

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("streamtv.user-state.data-dir", () -> dataDir.toAbsolutePath().toString());
	}

	@BeforeEach
	void setUp() {
		this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
	}

	@Test
	void readsUpdatesAndValidatesPreferencesAndPlaybackProgress() throws Exception {
		mockMvc.perform(get("/api/preferences"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.subtitleColor").value("white"))
				.andExpect(jsonPath("$.subtitleSize").value("medium"));

		String validPrefs = """
				{
				  "subtitleColor": "yellow",
				  "subtitleSize": "xlarge",
				  "subtitleBackground": "dark",
				  "preferredAudioLanguage": "por",
				  "preferredSubtitleLanguage": "pt-br",
				  "subtitleVerticalPosition": 34
				}
				""";
		mockMvc.perform(put("/api/preferences")
						.contentType(MediaType.APPLICATION_JSON)
						.content(validPrefs))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.subtitleColor").value("yellow"))
				.andExpect(jsonPath("$.subtitleSize").value("xlarge"))
				.andExpect(jsonPath("$.subtitleVerticalPosition").value(34))
				.andExpect(jsonPath("$.preferredSubtitleLanguage").value("pt-br"));

		String invalidPrefs = """
				{
				  "subtitleColor": "neon-rainbow",
				  "subtitleSize": "medium",
				  "subtitleBackground": "dark",
				  "preferredAudioLanguage": "auto",
				  "preferredSubtitleLanguage": "auto"
				}
				""";
		mockMvc.perform(put("/api/preferences")
						.contentType(MediaType.APPLICATION_JSON)
						.content(invalidPrefs))
				.andExpect(status().isBadRequest());

		String progressJson = """
				{
				  "positionSeconds": 640.5,
				  "durationSeconds": 3600.0,
				  "audioIndex": 1,
				  "subtitleId": "ext-0",
				  "subtitleOffsetMs": 2500
				}
				""";
		mockMvc.perform(put("/api/progress/sample-1")
						.contentType(MediaType.APPLICATION_JSON)
						.content(progressJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mediaId").value("sample-1"))
				.andExpect(jsonPath("$.subtitleOffsetMs").value(2500))
				.andExpect(jsonPath("$.completed").value(false));

		String outOfRangeOffset = """
				{
				  "positionSeconds": 10.0,
				  "durationSeconds": 3600.0,
				  "subtitleOffsetMs": 999999
				}
				""";
		mockMvc.perform(put("/api/progress/sample-1")
						.contentType(MediaType.APPLICATION_JSON)
						.content(outOfRangeOffset))
				.andExpect(status().isBadRequest());

		mockMvc.perform(get("/api/progress"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].mediaId").value("sample-1"))
				.andExpect(jsonPath("$[0].positionSeconds").value(640.5));

		mockMvc.perform(delete("/api/progress/sample-1"))
				.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/progress"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$").isEmpty());
	}
}
