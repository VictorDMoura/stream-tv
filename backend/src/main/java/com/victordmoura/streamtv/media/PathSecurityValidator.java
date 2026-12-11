package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

@Component
public class PathSecurityValidator {

	public Optional<Path> resolveRealRoot(Path configuredRoot) {
		if (configuredRoot == null) {
			return Optional.empty();
		}
		Path normalized = configuredRoot.toAbsolutePath().normalize();
		if (!Files.isDirectory(normalized)) {
			return Optional.empty();
		}
		try {
			return Optional.of(normalized.toRealPath());
		}
		catch (IOException ex) {
			return Optional.empty();
		}
	}

	public Optional<Path> resolveConfinedFile(Path realRoot, Path candidate) {
		if (realRoot == null || candidate == null) {
			return Optional.empty();
		}
		try {
			Path realFile = candidate.toRealPath();
			if (!realFile.startsWith(realRoot)) {
				return Optional.empty();
			}
			if (!Files.isRegularFile(realFile) || !Files.isReadable(realFile)) {
				return Optional.empty();
			}
			return Optional.of(realFile);
		}
		catch (IOException ex) {
			return Optional.empty();
		}
	}

	public boolean isWithinAnyRoot(Path file, List<Path> realRoots) {
		if (file == null || realRoots == null || realRoots.isEmpty()) {
			return false;
		}
		try {
			Path realFile = file.toRealPath();
			if (!Files.isRegularFile(realFile) || !Files.isReadable(realFile)) {
				return false;
			}
			return realRoots.stream().anyMatch(realFile::startsWith);
		}
		catch (IOException ex) {
			return false;
		}
	}
}
