package com.victordmoura.streamtv.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.victordmoura.streamtv.config.CacheProperties;
import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.hls.HlsSessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class CacheRetentionService {

	private static final Logger log = LoggerFactory.getLogger(CacheRetentionService.class);

	private final CacheProperties cacheProperties;
	private final FfmpegProperties ffmpegProperties;
	private final HlsSessionService hlsSessionService;
	private final Clock clock;

	@Autowired
	public CacheRetentionService(
			CacheProperties cacheProperties,
			FfmpegProperties ffmpegProperties,
			HlsSessionService hlsSessionService
	) {
		this(cacheProperties, ffmpegProperties, hlsSessionService, Clock.systemUTC());
	}

	CacheRetentionService(
			CacheProperties cacheProperties,
			FfmpegProperties ffmpegProperties,
			HlsSessionService hlsSessionService,
			Clock clock
	) {
		this.cacheProperties = cacheProperties;
		this.ffmpegProperties = ffmpegProperties;
		this.hlsSessionService = hlsSessionService;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${streamtv.cache.cleanup-interval:PT30M}")
	public void scheduledCleanup() {
		if (!cacheProperties.enabled()) {
			return;
		}
		runCleanup();
	}

	public CacheCleanupReport runCleanup() {
		return runCleanup(cacheProperties.maxSizeBytes());
	}

	CacheCleanupReport runCleanup(long maxSizeBytes) {
		Path cacheRoot = ffmpegProperties.cacheDirPath().toAbsolutePath().normalize();
		if (!Files.isDirectory(cacheRoot)) {
			return CacheCleanupReport.empty();
		}

		Path realCacheRoot;
		try {
			realCacheRoot = cacheRoot.toRealPath();
		}
		catch (IOException ex) {
			log.warn("Unable to resolve cache directory {}: {}", cacheRoot, ex.getMessage());
			return CacheCleanupReport.empty();
		}

		Instant now = clock.instant();
		Set<Path> protectedDirs = hlsSessionService.activeSessionDirectories();
		List<CacheEntry> entries = collectEntries(realCacheRoot, protectedDirs);

		long totalBytes = entries.stream().mapToLong(CacheEntry::sizeBytes).sum();
		long reclaimedBytes = 0L;
		int deletedEntries = 0;

		Instant hlsCutoff = now.minus(Duration.ofHours(cacheProperties.hlsTtlHours()));
		Instant subtitleCutoff = now.minus(Duration.ofHours(cacheProperties.subtitleTtlHours()));

		List<CacheEntry> remaining = new ArrayList<>();
		for (CacheEntry entry : entries) {
			Instant cutoff = entry.kind() == EntryKind.HLS_SESSION ? hlsCutoff : subtitleCutoff;
			if (!entry.protectedActive() && entry.lastModified().isBefore(cutoff)) {
				if (deleteConfined(realCacheRoot, entry.path())) {
					reclaimedBytes += entry.sizeBytes();
					deletedEntries++;
					continue;
				}
			}
			remaining.add(entry);
		}

		long currentBytes = totalBytes - reclaimedBytes;
		if (currentBytes > maxSizeBytes) {
			remaining.sort(Comparator.comparing(CacheEntry::lastModified));
			for (CacheEntry entry : remaining) {
				if (currentBytes <= maxSizeBytes) {
					break;
				}
				if (entry.protectedActive()) {
					continue;
				}
				if (deleteConfined(realCacheRoot, entry.path())) {
					reclaimedBytes += entry.sizeBytes();
					currentBytes -= entry.sizeBytes();
					deletedEntries++;
				}
			}
		}

		pruneEmptyHlsMediaDirs(realCacheRoot.resolve("hls"));

		if (deletedEntries > 0) {
			log.info(
					"Cache retention reclaimed {} bytes ({} entries); remaining {} / {} bytes",
					reclaimedBytes,
					deletedEntries,
					Math.max(0L, currentBytes),
					maxSizeBytes
			);
		}

		return new CacheCleanupReport(deletedEntries, reclaimedBytes, Math.max(0L, currentBytes));
	}

	private List<CacheEntry> collectEntries(Path realCacheRoot, Set<Path> protectedDirs) {
		List<CacheEntry> entries = new ArrayList<>();
		collectHlsSessions(realCacheRoot.resolve("hls"), protectedDirs, entries);
		collectSubtitles(realCacheRoot.resolve("subtitles"), entries);
		collectSubtitles(realCacheRoot.resolve("previews"), entries);
		return entries;
	}

	private void collectHlsSessions(Path hlsRoot, Set<Path> protectedDirs, List<CacheEntry> out) {
		if (!Files.isDirectory(hlsRoot)) {
			return;
		}
		try (Stream<Path> mediaDirs = Files.list(hlsRoot)) {
			mediaDirs.filter(path -> Files.isDirectory(path) && !Files.isSymbolicLink(path))
					.forEach(mediaDir -> collectHlsMediaDir(mediaDir, protectedDirs, out));
		}
		catch (IOException ex) {
			log.debug("Failed to list HLS cache root {}: {}", hlsRoot, ex.getMessage());
		}
	}

	private void collectHlsMediaDir(Path mediaDir, Set<Path> protectedDirs, List<CacheEntry> out) {
		try (Stream<Path> sessionDirs = Files.list(mediaDir)) {
			sessionDirs.filter(path -> Files.isDirectory(path) && !Files.isSymbolicLink(path))
					.forEach(sessionDir -> {
						DirectoryStats stats = measureDirectory(sessionDir);
						Path normalized = sessionDir.toAbsolutePath().normalize();
						boolean isProtected = isPathProtected(normalized, protectedDirs);
						out.add(new CacheEntry(
								EntryKind.HLS_SESSION,
								normalized,
								stats.totalBytes(),
								stats.latestModified(),
								isProtected
						));
					});
		}
		catch (IOException ex) {
			log.debug("Failed to list HLS media dir {}: {}", mediaDir, ex.getMessage());
		}
	}

	private boolean isPathProtected(Path candidate, Set<Path> protectedDirs) {
		if (protectedDirs.contains(candidate)) {
			return true;
		}
		try {
			Path realCandidate = candidate.toRealPath();
			for (Path dir : protectedDirs) {
				if (dir.equals(realCandidate)) {
					return true;
				}
				if (Files.exists(dir) && dir.toRealPath().equals(realCandidate)) {
					return true;
				}
			}
		}
		catch (IOException ignored) {
			// Fall back to normalized comparison already done above
		}
		return false;
	}

	private void collectSubtitles(Path subtitlesRoot, List<CacheEntry> out) {
		if (!Files.isDirectory(subtitlesRoot)) {
			return;
		}
		try (Stream<Path> files = Files.list(subtitlesRoot)) {
			files.filter(path -> Files.isRegularFile(path) && !Files.isSymbolicLink(path))
					.filter(path -> !path.getFileName().toString().endsWith(".tmp"))
					.forEach(file -> {
						try {
							long size = Files.size(file);
							Instant modified = Files.getLastModifiedTime(file).toInstant();
							out.add(new CacheEntry(
									EntryKind.SUBTITLE_FILE,
									file.toAbsolutePath().normalize(),
									size,
									modified,
									false
							));
						}
						catch (IOException ex) {
							log.debug(
									"Skipping unreadable subtitle cache {}: {}",
									file,
									ex.getMessage()
							);
						}
					});
		}
		catch (IOException ex) {
			log.debug("Failed to list subtitles cache dir {}: {}", subtitlesRoot, ex.getMessage());
		}
	}

	private DirectoryStats measureDirectory(Path dir) {
		long totalBytes = 0L;
		Instant latest = Instant.EPOCH;
		try {
			latest = Files.getLastModifiedTime(dir).toInstant();
			try (Stream<Path> walk = Files.walk(dir)) {
				for (Path path : walk.toList()) {
					if (Files.isRegularFile(path) && !Files.isSymbolicLink(path)) {
						totalBytes += Files.size(path);
						Instant fileMod = Files.getLastModifiedTime(path).toInstant();
						if (fileMod.isAfter(latest)) {
							latest = fileMod;
						}
					}
				}
			}
		}
		catch (IOException ex) {
			log.debug("Failed to measure cache directory {}: {}", dir, ex.getMessage());
		}
		return new DirectoryStats(totalBytes, latest);
	}

	private boolean deleteConfined(Path realCacheRoot, Path target) {
		try {
			if (Files.isSymbolicLink(target) || !Files.exists(target)) {
				return false;
			}
			Path realTarget = target.toRealPath();
			if (!realTarget.startsWith(realCacheRoot) || realTarget.equals(realCacheRoot)) {
				log.warn("Blocked cache deletion outside cache root: {}", target);
				return false;
			}
			if (Files.isDirectory(realTarget)) {
				try (Stream<Path> walk = Files.walk(realTarget)) {
					List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
					for (Path path : paths) {
						Files.deleteIfExists(path);
					}
				}
			}
			else {
				Files.deleteIfExists(realTarget);
			}
			return !Files.exists(realTarget);
		}
		catch (IOException ex) {
			log.debug("Failed to delete cache entry {}: {}", target, ex.getMessage());
			return false;
		}
	}

	private void pruneEmptyHlsMediaDirs(Path hlsRoot) {
		if (!Files.isDirectory(hlsRoot)) {
			return;
		}
		try (Stream<Path> mediaDirs = Files.list(hlsRoot)) {
			for (Path dir : mediaDirs.toList()) {
				if (Files.isDirectory(dir) && !Files.isSymbolicLink(dir)) {
					try (Stream<Path> children = Files.list(dir)) {
						if (children.findAny().isEmpty()) {
							Files.deleteIfExists(dir);
						}
					}
					catch (IOException ignored) {
						// Best-effort cleanup of empty parent folder
					}
				}
			}
		}
		catch (IOException ignored) {
			// Best-effort cleanup
		}
	}

	public record CacheCleanupReport(int deletedEntries, long reclaimedBytes, long remainingBytes) {
		public static CacheCleanupReport empty() {
			return new CacheCleanupReport(0, 0L, 0L);
		}
	}

	private enum EntryKind {
		HLS_SESSION,
		SUBTITLE_FILE
	}

	private record CacheEntry(
			EntryKind kind,
			Path path,
			long sizeBytes,
			Instant lastModified,
			boolean protectedActive
	) {
	}

	private record DirectoryStats(long totalBytes, Instant latestModified) {
	}
}
