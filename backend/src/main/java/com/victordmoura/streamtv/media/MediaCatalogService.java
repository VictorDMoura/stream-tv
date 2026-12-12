package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.victordmoura.streamtv.config.MediaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class MediaCatalogService {

	private static final Logger log = LoggerFactory.getLogger(MediaCatalogService.class);
	private static final long CATALOG_CACHE_TTL_NANOS = TimeUnit.SECONDS.toNanos(5);

	private final MediaProperties properties;
	private final PathSecurityValidator pathSecurityValidator;
	private final Map<String, String> knownTitles = new ConcurrentHashMap<>();
	private final AtomicReference<CachedCatalog> cachedCatalog = new AtomicReference<>();

	public MediaCatalogService(MediaProperties properties, PathSecurityValidator pathSecurityValidator) {
		this.properties = properties;
		this.pathSecurityValidator = pathSecurityValidator;
	}

	public List<MediaItem> listMedia() {
		return listMedia(false);
	}

	public List<MediaItem> listMedia(boolean forceRefresh) {
		return getCatalog(forceRefresh).values().stream()
				.map(MediaAsset::item)
				.sorted(Comparator.comparing(MediaItem::title, String.CASE_INSENSITIVE_ORDER))
				.toList();
	}

	public MediaItem getMedia(String id) {
		return resolveAsset(id).item();
	}

	public Optional<String> findCachedTitle(String id) {
		if (id == null || id.isBlank()) {
			return Optional.empty();
		}
		String cached = knownTitles.get(id);
		if (cached != null) {
			return Optional.of(cached);
		}
		MediaAsset asset = getCatalog(false).get(id);
		return asset != null ? Optional.of(asset.item().title()) : Optional.empty();
	}

	public MediaAsset resolveAsset(String id) {
		if (id == null || id.isBlank()) {
			throw new MediaNotFoundException("");
		}
		MediaAsset asset = getCatalog(false).get(id);
		if (asset == null) {
			asset = getCatalog(true).get(id);
		}
		if (asset == null) {
			throw new MediaNotFoundException(id);
		}
		List<Path> realRoots = resolveConfiguredRoots();
		if (!pathSecurityValidator.isWithinAnyRoot(asset.filePath(), realRoots)) {
			throw new MediaNotFoundException(id);
		}
		return asset;
	}

	private Map<String, MediaAsset> getCatalog(boolean forceRefresh) {
		long now = System.nanoTime();
		CachedCatalog current = cachedCatalog.get();
		if (!forceRefresh && current != null && (now - current.capturedAtNanos()) < CATALOG_CACHE_TTL_NANOS) {
			return current.entries();
		}
		Map<String, MediaAsset> fresh = Map.copyOf(scanLibrary());
		cachedCatalog.set(new CachedCatalog(fresh, now));
		return fresh;
	}

	private List<Path> resolveConfiguredRoots() {
		List<Path> roots = new ArrayList<>();
		for (Path configuredRoot : properties.libraryDirPaths()) {
			pathSecurityValidator.resolveRealRoot(configuredRoot).ifPresent(roots::add);
		}
		return roots;
	}

	private Map<String, MediaAsset> scanLibrary() {
		Map<String, MediaAsset> catalog = new LinkedHashMap<>();
		List<Path> configuredDirs = properties.libraryDirPaths();

		for (int rootIndex = 0; rootIndex < configuredDirs.size(); rootIndex++) {
			Optional<Path> maybeRoot = pathSecurityValidator.resolveRealRoot(configuredDirs.get(rootIndex));
			if (maybeRoot.isEmpty()) {
				continue;
			}
			Path realRoot = maybeRoot.get();
			scanRoot(rootIndex, realRoot, catalog);
		}

		return catalog;
	}

	private void scanRoot(int rootIndex, Path realRoot, Map<String, MediaAsset> catalog) {
		try (Stream<Path> stream = Files.walk(realRoot)) {
			stream.filter(path -> !Files.isDirectory(path))
					.forEach(candidate -> indexCandidate(rootIndex, realRoot, candidate, catalog));
		}
		catch (IOException ex) {
			log.warn("Failed to scan media directory {}: {}", realRoot, ex.getMessage());
		}
	}

	private void indexCandidate(int rootIndex, Path realRoot, Path candidate, Map<String, MediaAsset> catalog) {
		Optional<Path> confined = pathSecurityValidator.resolveConfinedFile(realRoot, candidate);
		if (confined.isEmpty()) {
			return;
		}
		Path realFile = confined.get();
		String fileName = realFile.getFileName().toString();
		String extension = extractExtension(fileName);
		if (!properties.allowedExtensions().contains(extension)) {
			return;
		}

		try {
			long sizeBytes = Files.size(realFile);
			Instant lastModified = Files.getLastModifiedTime(realFile).toInstant();
			String relativePath = realRoot.relativize(realFile).toString().replace('\\', '/');
			String folder = extractRelativeFolder(relativePath);
			String id = generateOpaqueId(rootIndex, relativePath);
			String title = formatTitle(fileName);
			String contentType = resolveContentType(realFile, extension);

			MediaItem item = new MediaItem(
					id, title, fileName, folder, contentType, sizeBytes, extension, lastModified
			);
			knownTitles.put(id, title);
			catalog.put(id, new MediaAsset(item, realFile));
		}
		catch (IOException ex) {
			log.debug("Skipping unreadable media file {}: {}", realFile, ex.getMessage());
		}
	}

	private String generateOpaqueId(int rootIndex, String relativePath) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest((rootIndex + ":" + relativePath).getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, 16));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 algorithm not available", ex);
		}
	}

	private String extractRelativeFolder(String relativePath) {
		int slash = relativePath.lastIndexOf('/');
		if (slash <= 0) {
			return "";
		}
		return relativePath.substring(0, slash);
	}

	private String extractExtension(String fileName) {
		int dot = fileName.lastIndexOf('.');
		if (dot < 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private String formatTitle(String fileName) {
		int dot = fileName.lastIndexOf('.');
		String base = dot > 0 ? fileName.substring(0, dot) : fileName;
		return base.replace('_', ' ').replace('.', ' ').replaceAll("\\s+", " ").trim();
	}

	private String resolveContentType(Path file, String extension) {
		return switch (extension) {
			case "mp4", "m4v" -> "video/mp4";
			case "webm" -> "video/webm";
			case "mkv" -> "video/x-matroska";
			case "mov" -> "video/quicktime";
			default -> probeFallbackContentType(file);
		};
	}

	private String probeFallbackContentType(Path file) {
		try {
			String probed = Files.probeContentType(file);
			return probed != null ? probed : "application/octet-stream";
		}
		catch (IOException ex) {
			return "application/octet-stream";
		}
	}

	private record CachedCatalog(Map<String, MediaAsset> entries, long capturedAtNanos) {
	}
}
