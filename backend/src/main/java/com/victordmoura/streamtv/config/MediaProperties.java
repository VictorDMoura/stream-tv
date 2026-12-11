package com.victordmoura.streamtv.config;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.media")
public record MediaProperties(
		@NotEmpty List<String> libraryDirs,
		@Min(1024) long chunkSizeBytes,
		@NotEmpty Set<String> allowedExtensions
) {
	public MediaProperties {
		libraryDirs = libraryDirs == null ? List.of("../media") : List.copyOf(libraryDirs);
		chunkSizeBytes = chunkSizeBytes <= 0 ? 1_048_576L : chunkSizeBytes;
		allowedExtensions = allowedExtensions == null
				? Set.of("mp4", "m4v", "webm", "mkv", "mov")
				: allowedExtensions.stream()
						.map(ext -> ext.toLowerCase().replaceFirst("^\\.", ""))
						.collect(Collectors.toUnmodifiableSet());
	}

	public List<Path> libraryDirPaths() {
		return libraryDirs.stream().map(Path::of).toList();
	}
}
