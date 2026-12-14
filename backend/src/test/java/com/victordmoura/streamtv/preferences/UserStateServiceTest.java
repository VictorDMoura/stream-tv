package com.victordmoura.streamtv.preferences;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.victordmoura.streamtv.config.UserStateProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class UserStateServiceTest {

	@Test
	void persistsPreferencesAndWatchProgressAcrossRestarts(@TempDir Path dataDir) {
		Clock fixedClock = Clock.fixed(Instant.parse("2026-12-12T15:00:00Z"), ZoneOffset.UTC);
		JsonMapper mapper = JsonMapper.builder().build();
		UserStateProperties props = new UserStateProperties(dataDir.toString());

		UserStateService firstInstance = new UserStateService(props, mapper, fixedClock);
		assertThat(firstInstance.getPreferences()).isEqualTo(UserPreferences.defaults());

		UserPreferences custom = new UserPreferences("yellow", "large", "opaque", "eng", "pt-br", 28);
		firstInstance.updatePreferences(custom);
		firstInstance.updateProgress(
				"movie-1", new UpdateProgressRequest(1250.0, 5000.0, 1, "ext-0", -1500)
		);
		firstInstance.updateProgress("movie-2", new UpdateProgressRequest(4900.0, 5000.0, 0, null));

		// Reload in a brand-new instance simulating server restart
		UserStateService reloaded = new UserStateService(props, mapper, fixedClock);
		assertThat(reloaded.getPreferences()).isEqualTo(custom);

		PlaybackProgress inProgress = reloaded.getProgress("movie-1").orElseThrow();
		assertThat(inProgress.positionSeconds()).isEqualTo(1250.0);
		assertThat(inProgress.completed()).isFalse();
		assertThat(inProgress.audioIndex()).isEqualTo(1);
		assertThat(inProgress.subtitleId()).isEqualTo("ext-0");
		assertThat(inProgress.subtitleOffsetMs()).isEqualTo(-1500);
		assertThat(reloaded.getPreferences().subtitleVerticalPosition()).isEqualTo(28);

		PlaybackProgress finished = reloaded.getProgress("movie-2").orElseThrow();
		assertThat(finished.completed()).isTrue();
		assertThat(finished.subtitleOffsetMs()).isZero();

		reloaded.clearProgress("movie-1");
		assertThat(reloaded.getProgress("movie-1")).isEmpty();
	}

	@Test
	void loadsLegacyStateFileWithoutSubtitleFields(@TempDir Path dataDir) throws Exception {
		String legacyJson = """
				{
				  "preferences": {
				    "subtitleColor": "yellow",
				    "subtitleSize": "medium",
				    "subtitleBackground": "dark",
				    "preferredAudioLanguage": "auto",
				    "preferredSubtitleLanguage": "auto"
				  },
				  "progress": {
				    "movie-9": {
				      "mediaId": "movie-9",
				      "positionSeconds": 2054.0,
				      "durationSeconds": 10473.0,
				      "audioIndex": 0,
				      "subtitleId": "ext-1",
				      "completed": false,
				      "updatedAt": "2026-12-12T17:23:05Z"
				    }
				  }
				}
				""";
		Files.writeString(dataDir.resolve("user-state.json"), legacyJson, StandardCharsets.UTF_8);

		UserStateService service = new UserStateService(
				new UserStateProperties(dataDir.toString()),
				JsonMapper.builder().build(),
				Clock.systemUTC()
		);

		assertThat(service.getPreferences().subtitleColor()).isEqualTo("yellow");
		assertThat(service.getPreferences().subtitleVerticalPosition())
				.isEqualTo(UserPreferences.DEFAULT_SUBTITLE_VERTICAL_POSITION);
		PlaybackProgress legacy = service.getProgress("movie-9").orElseThrow();
		assertThat(legacy.positionSeconds()).isEqualTo(2054.0);
		assertThat(legacy.subtitleOffsetMs()).isZero();
	}

	@Test
	void fallsBackGracefullyWhenStateFileIsCorrupt(@TempDir Path dataDir) throws Exception {
		Files.writeString(dataDir.resolve("user-state.json"), "{invalid-json", StandardCharsets.UTF_8);
		UserStateService service = new UserStateService(
				new UserStateProperties(dataDir.toString()),
				JsonMapper.builder().build(),
				Clock.systemUTC()
		);

		assertThat(service.getPreferences()).isEqualTo(UserPreferences.defaults());
		assertThat(service.listProgress()).isEmpty();
	}
}
