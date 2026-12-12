package com.victordmoura.streamtv.config;

import java.nio.file.Path;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "streamtv.web")
public record WebProperties(String staticDir) {

	public Optional<Path> staticDirPath() {
		if (staticDir == null || staticDir.isBlank()) {
			return Optional.empty();
		}
		return Optional.of(Path.of(staticDir).toAbsolutePath().normalize());
	}
}
