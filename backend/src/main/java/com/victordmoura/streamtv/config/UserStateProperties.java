package com.victordmoura.streamtv.config;

import java.nio.file.Path;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.user-state")
public record UserStateProperties(@NotBlank String dataDir) {

	public UserStateProperties {
		dataDir = (dataDir == null || dataDir.isBlank()) ? "../data" : dataDir;
	}

	public Path stateFilePath() {
		return Path.of(dataDir).toAbsolutePath().normalize().resolve("user-state.json");
	}
}
