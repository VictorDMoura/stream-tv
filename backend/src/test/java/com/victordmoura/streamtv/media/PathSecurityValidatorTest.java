package com.victordmoura.streamtv.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class PathSecurityValidatorTest {

	private final PathSecurityValidator validator = new PathSecurityValidator();

	@Test
	void allowsFileInsideLibraryRoot(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path nested = Files.createDirectory(library.resolve("movies"));
		Path video = Files.writeString(nested.resolve("sample.mp4"), "fake-mp4-data");

		Path realRoot = validator.resolveRealRoot(library).orElseThrow();
		Optional<Path> resolved = validator.resolveConfinedFile(realRoot, video);

		assertThat(resolved).isPresent();
		assertThat(validator.isWithinAnyRoot(resolved.get(), List.of(realRoot))).isTrue();
	}

	@Test
	void rejectsPathTraversalOutsideLibraryRoot(@TempDir Path tempDir) throws Exception {
		Path library = Files.createDirectory(tempDir.resolve("library"));
		Path secret = Files.writeString(tempDir.resolve("secret.mp4"), "top-secret");
		Path traversalAttempt = library.resolve("../secret.mp4");

		Path realRoot = validator.resolveRealRoot(library).orElseThrow();

		assertThat(validator.resolveConfinedFile(realRoot, traversalAttempt)).isEmpty();
		assertThat(validator.isWithinAnyRoot(secret, List.of(realRoot))).isFalse();
	}
}
