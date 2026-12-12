package com.victordmoura.streamtv.hls;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.media.MediaAsset;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class HlsSessionService {

	private static final Logger log = LoggerFactory.getLogger(HlsSessionService.class);
	private static final Pattern SAFE_SEGMENT_PATTERN = Pattern.compile("^seg_\\d{5}\\.ts$");
	private static final long POLL_INTERVAL_MS = 150L;

	private final FfmpegProperties properties;
	private final HlsCommandBuilder commandBuilder;
	private final HlsProcessLauncher processLauncher;
	private final Map<SessionKey, ManagedSession> sessions = new ConcurrentHashMap<>();
	private final Map<SessionKey, Object> locks = new ConcurrentHashMap<>();

	public HlsSessionService(
			FfmpegProperties properties,
			HlsCommandBuilder commandBuilder,
			HlsProcessLauncher processLauncher
	) {
		this.properties = properties;
		this.commandBuilder = commandBuilder;
		this.processLauncher = processLauncher;
	}

	public Resource resolvePlaylist(MediaAsset asset, MediaProbeInfo probeInfo, int audioIndex) {
		validateAudioIndex(probeInfo, audioIndex);
		SessionKey key = sessionKey(asset, audioIndex);
		Path sessionDir = resolveSessionDir(key);
		Path playlistPath = sessionDir.resolve("index.m3u8");

		Object lock = locks.computeIfAbsent(key, ignored -> new Object());
		synchronized (lock) {
			ManagedSession existing = sessions.get(key);
			if (existing != null) {
				existing.touch();
				if (isPlaylistReady(playlistPath)) {
					return new FileSystemResource(playlistPath);
				}
			}

			if (isCompletedPlaylistOnDisk(playlistPath)) {
				sessions.put(key, ManagedSession.completed(sessionDir, asset.item().title()));
				return new FileSystemResource(playlistPath);
			}

			stopOtherAudioSessionsForMedia(asset.item().id(), audioIndex);

			if (existing == null || !existing.isRunning()) {
				startFfmpegSession(key, asset, probeInfo, audioIndex, sessionDir);
			}
		}

		waitForPlaylist(key, playlistPath);
		return new FileSystemResource(playlistPath);
	}

	public Resource resolveSegment(MediaAsset asset, int audioIndex, String segmentName) {
		if (segmentName == null || !SAFE_SEGMENT_PATTERN.matcher(segmentName).matches()) {
			throw new HlsSegmentNotFoundException(segmentName == null ? "" : segmentName);
		}
		if (audioIndex < 0) {
			throw new AudioTrackNotFoundException(audioIndex);
		}

		SessionKey key = sessionKey(asset, audioIndex);
		ManagedSession session = sessions.get(key);
		if (session != null) {
			session.touch();
		}

		Path sessionDir = resolveSessionDir(key);
		if (!Files.isDirectory(sessionDir)) {
			throw new HlsSegmentNotFoundException(segmentName);
		}

		try {
			Path realDir = sessionDir.toRealPath();
			Path candidate = realDir.resolve(segmentName).normalize();
			if (!Files.isRegularFile(candidate)) {
				throw new HlsSegmentNotFoundException(segmentName);
			}
			Path realSegment = candidate.toRealPath();
			if (!realSegment.startsWith(realDir)) {
				throw new HlsSegmentNotFoundException(segmentName);
			}
			return new FileSystemResource(realSegment);
		}
		catch (IOException ex) {
			throw new HlsSegmentNotFoundException(segmentName);
		}
	}

	@Scheduled(fixedDelayString = "${streamtv.ffmpeg.hls-cleanup-interval:PT5M}")
	public void stopIdleSessions() {
		Instant cutoff = Instant.now().minus(Duration.ofMinutes(properties.hlsSessionIdleMinutes()));
		sessions.forEach((key, session) -> {
			if (session.isRunning() && session.lastAccessed().isBefore(cutoff)) {
				log.info(
						"Stopping idle HLS FFmpeg session for media {} audio {}",
						key.mediaId(),
						key.audioIndex()
				);
				session.stop();
			}
		});
	}

	@PreDestroy
	public void shutdownAllSessions() {
		sessions.values().forEach(ManagedSession::stop);
		sessions.clear();
	}

	public List<ActiveHlsSession> listActiveSessions() {
		return sessions.entrySet().stream()
				.map(entry -> new ActiveHlsSession(
						entry.getKey().mediaId(),
						entry.getValue().mediaTitle(),
						entry.getKey().audioIndex(),
						entry.getValue().isRunning(),
						entry.getValue().pidOrMinusOne(),
						entry.getValue().lastAccessed()
				))
				.sorted(Comparator.comparing(ActiveHlsSession::running)
						.reversed()
						.thenComparing(
								ActiveHlsSession::lastAccessed,
								Comparator.reverseOrder()
						))
				.toList();
	}

	public Set<Path> activeSessionDirectories() {
		Instant activeCutoff = Instant.now().minus(Duration.ofMinutes(properties.hlsSessionIdleMinutes()));
		return sessions.values().stream()
				.filter(session -> session.isRunning() || session.lastAccessed().isAfter(activeCutoff))
				.map(session -> session.sessionDir().toAbsolutePath().normalize())
				.collect(Collectors.toUnmodifiableSet());
	}

	private void validateAudioIndex(MediaProbeInfo probeInfo, int audioIndex) {
		if (audioIndex < 0) {
			throw new AudioTrackNotFoundException(audioIndex);
		}
		int trackCount = probeInfo != null ? probeInfo.audioTracks().size() : 0;
		if (trackCount == 0) {
			if (audioIndex != 0) {
				throw new AudioTrackNotFoundException(audioIndex);
			}
			return;
		}
		if (audioIndex >= trackCount) {
			throw new AudioTrackNotFoundException(audioIndex);
		}
	}

	private void startFfmpegSession(
			SessionKey key,
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir
	) {
		try {
			Files.createDirectories(sessionDir);
			cleanDirectoryFiles(sessionDir);
			List<String> command = commandBuilder.buildCommand(
					asset.filePath(), probeInfo, audioIndex, sessionDir
			);
			HlsProcessLauncher.HlsProcessHandle handle = processLauncher.start(command);
			sessions.put(key, ManagedSession.running(sessionDir, asset.item().title(), handle));
		}
		catch (IOException ex) {
			log.warn(
					"Unable to start FFmpeg HLS session for {}: {}",
					asset.item().fileName(),
					ex.getMessage()
			);
			throw new HlsUnavailableException("HLS transcoding engine is unavailable");
		}
	}

	private void waitForPlaylist(SessionKey key, Path playlistPath) {
		long deadline = System.nanoTime()
				+ Duration.ofSeconds(properties.hlsStartupTimeoutSeconds()).toNanos();

		while (System.nanoTime() < deadline) {
			if (isPlaylistReady(playlistPath)) {
				return;
			}
			ManagedSession session = sessions.get(key);
			if (session != null && !session.isRunning()) {
				if (isPlaylistReady(playlistPath)) {
					return;
				}
				throw new HlsUnavailableException("FFmpeg exited before generating HLS playlist");
			}
			try {
				Thread.sleep(POLL_INTERVAL_MS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new HlsUnavailableException("Interrupted while waiting for HLS playlist");
			}
		}

		ManagedSession session = sessions.get(key);
		if (session != null) {
			session.stop();
		}
		throw new HlsUnavailableException("Timed out waiting for HLS playlist generation");
	}

	private void stopOtherAudioSessionsForMedia(String mediaId, int activeAudioIndex) {
		sessions.forEach((key, session) -> {
			boolean otherAudio = key.mediaId().equals(mediaId) && key.audioIndex() != activeAudioIndex;
			if (otherAudio && session.isRunning()) {
				log.info(
						"Stopping previous audio HLS session {} for media {}",
						key.audioIndex(),
						mediaId
				);
				session.stop();
			}
		});
	}

	private boolean isPlaylistReady(Path playlistPath) {
		try {
			if (!Files.isRegularFile(playlistPath) || Files.size(playlistPath) == 0) {
				return false;
			}
			String content = Files.readString(playlistPath);
			return content.contains("#EXTINF:");
		}
		catch (IOException ex) {
			return false;
		}
	}

	private boolean isCompletedPlaylistOnDisk(Path playlistPath) {
		try {
			if (!Files.isRegularFile(playlistPath)) {
				return false;
			}
			String content = Files.readString(playlistPath);
			return content.contains("#EXT-X-ENDLIST");
		}
		catch (IOException ex) {
			return false;
		}
	}

	private void cleanDirectoryFiles(Path directory) throws IOException {
		try (var files = Files.list(directory)) {
			files.filter(Files::isRegularFile).forEach(path -> {
				try {
					Files.deleteIfExists(path);
				}
				catch (IOException ignored) {
					// Best-effort cleanup of stale segments
				}
			});
		}
	}

	private SessionKey sessionKey(MediaAsset asset, int audioIndex) {
		return new SessionKey(asset.item().id(), audioIndex, asset.item().lastModified().toEpochMilli());
	}

	private Path resolveSessionDir(SessionKey key) {
		Path cacheRoot = properties.cacheDirPath().toAbsolutePath().normalize();
		String safeMediaId = key.mediaId().replaceAll("[^A-Za-z0-9_-]", "_");
		return cacheRoot.resolve("hls")
				.resolve(safeMediaId)
				.resolve("a" + key.audioIndex() + "-" + key.lastModifiedMillis());
	}

	public record ActiveHlsSession(
			String mediaId,
			String mediaTitle,
			int audioIndex,
			boolean running,
			long pid,
			Instant lastAccessed
	) {
	}

	private record SessionKey(String mediaId, int audioIndex, long lastModifiedMillis) {
	}

	private static final class ManagedSession {

		private final Path sessionDir;
		private final String mediaTitle;
		private final HlsProcessLauncher.HlsProcessHandle handle;
		private final AtomicReference<Instant> lastAccessed;

		private ManagedSession(Path sessionDir, String mediaTitle, HlsProcessLauncher.HlsProcessHandle handle) {
			this.sessionDir = sessionDir;
			this.mediaTitle = mediaTitle;
			this.handle = handle;
			this.lastAccessed = new AtomicReference<>(Instant.now());
		}

		private static ManagedSession running(
				Path sessionDir,
				String mediaTitle,
				HlsProcessLauncher.HlsProcessHandle handle
		) {
			return new ManagedSession(sessionDir, mediaTitle, handle);
		}

		private static ManagedSession completed(Path sessionDir, String mediaTitle) {
			return new ManagedSession(sessionDir, mediaTitle, null);
		}

		private String mediaTitle() {
			return mediaTitle;
		}

		private boolean isRunning() {
			return handle != null && handle.isAlive();
		}

		private long pidOrMinusOne() {
			return handle != null && handle.isAlive() ? handle.pidOrMinusOne() : -1L;
		}

		private Instant lastAccessed() {
			return lastAccessed.get();
		}

		private void touch() {
			lastAccessed.set(Instant.now());
		}

		private void stop() {
			if (handle != null) {
				handle.stop();
			}
		}

		@SuppressWarnings("unused")
		private Path sessionDir() {
			return sessionDir;
		}
	}
}
