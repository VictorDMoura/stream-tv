package com.victordmoura.streamtv.hls;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.media.MediaAsset;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class HlsSessionService {

	private static final Logger log = LoggerFactory.getLogger(HlsSessionService.class);
	private static final Pattern SAFE_SEGMENT_PATTERN = Pattern.compile("^seg_(\\d{5})\\.ts$");
	private static final Pattern EXTINF_DURATION_PATTERN = Pattern.compile("#EXTINF:([0-9]+(?:\\.[0-9]+)?)");
	private static final long POLL_INTERVAL_MS = 120L;
	private static final long MAX_RESUME_WAIT_SECONDS = 8L;
	private static final int SEEK_LOOKAHEAD_SEGMENTS = 6;
	private static final String VOD_INTERNAL_PLAYLIST = "ffmpeg.m3u8";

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
		return resolvePlaylist(asset, probeInfo, audioIndex, 0.0);
	}

	public Resource resolvePlaylist(
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			double startSeconds
	) {
		validateAudioIndex(probeInfo, audioIndex);
		double targetSeconds = Double.isFinite(startSeconds) && startSeconds > 0.0 ? startSeconds : 0.0;
		SessionKey key = sessionKey(asset, audioIndex);
		Path sessionDir = resolveSessionDir(key);

		if (useSyntheticVod(probeInfo)) {
			return resolveSyntheticVodPlaylist(
					key, asset, probeInfo, audioIndex, sessionDir, targetSeconds
			);
		}

		Path playlistPath = sessionDir.resolve("index.m3u8");
		Object lock = locks.computeIfAbsent(key, ignored -> new Object());
		synchronized (lock) {
			ManagedSession existing = sessions.get(key);
			if (existing != null) {
				existing.touch();
				if (isPlaylistReady(playlistPath, targetSeconds)) {
					return new FileSystemResource(playlistPath);
				}
			}

			if (isCompletedPlaylistOnDisk(playlistPath)) {
				sessions.put(key, ManagedSession.completed(sessionDir, asset.item().title()));
				return new FileSystemResource(playlistPath);
			}

			stopOtherAudioSessionsForMedia(asset.item().id(), audioIndex);

			if (existing == null || !existing.isRunning()) {
				startFfmpegSession(
						key, asset, probeInfo, audioIndex, sessionDir, 0, "index.m3u8", true
				);
			}
		}

		waitForPlaylist(key, playlistPath, targetSeconds);
		return new FileSystemResource(playlistPath);
	}

	public Resource resolveSegment(MediaAsset asset, int audioIndex, String segmentName) {
		return resolveSegment(asset, null, audioIndex, segmentName);
	}

	public Resource resolveSegment(
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			String segmentName
	) {
		if (segmentName == null) {
			throw new HlsSegmentNotFoundException("");
		}
		Matcher matcher = SAFE_SEGMENT_PATTERN.matcher(segmentName);
		if (!matcher.matches()) {
			throw new HlsSegmentNotFoundException(segmentName);
		}
		if (audioIndex < 0) {
			throw new AudioTrackNotFoundException(audioIndex);
		}

		int segmentIndex = Integer.parseInt(matcher.group(1));
		SessionKey key = sessionKey(asset, audioIndex);
		ManagedSession session = sessions.get(key);
		if (session != null) {
			session.touch();
		}

		Path sessionDir = resolveSessionDir(key);
		Path directFile = sessionDir.resolve(segmentName);
		if (isReadySegmentFile(directFile)) {
			return resolveConfinedSegment(sessionDir, segmentName);
		}

		if (useSyntheticVod(probeInfo)) {
			int totalSegments = computeSegmentCount(
					probeInfo.durationSeconds(), properties.hlsSegmentSeconds()
			);
			if (segmentIndex >= totalSegments) {
				throw new HlsSegmentNotFoundException(segmentName);
			}
			ensureVodSegmentAvailable(
					key, asset, probeInfo, audioIndex, sessionDir, segmentIndex, segmentName
			);
			return resolveConfinedSegment(sessionDir, segmentName);
		}

		return resolveConfinedSegment(sessionDir, segmentName);
	}

	@Scheduled(fixedDelayString = "${streamtv.ffmpeg.hls-cleanup-interval:PT30S}")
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

	private Resource resolveSyntheticVodPlaylist(
			SessionKey key,
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir,
			double targetSeconds
	) {
		int segmentSeconds = properties.hlsSegmentSeconds();
		int totalSegments = computeSegmentCount(probeInfo.durationSeconds(), segmentSeconds);
		int targetSegment = targetSeconds > 0.0
				? Math.min(totalSegments - 1, (int) Math.floor(targetSeconds / segmentSeconds))
				: 0;
		Path warmupSegment = sessionDir.resolve(segmentFileName(targetSegment));
		boolean needWarmup = false;
		ManagedSession activeSession = null;

		Object lock = locks.computeIfAbsent(key, ignored -> new Object());
		synchronized (lock) {
			stopOtherAudioSessionsForMedia(asset.item().id(), audioIndex);
			ManagedSession existing = sessions.get(key);
			if (existing != null) {
				existing.touch();
			}
			boolean covered = isSegmentCoveredBy(sessionDir, existing, targetSegment);
			if (!isReadySegmentFile(warmupSegment) && !covered) {
				if (existing != null) {
					existing.markSuperseded();
					existing.stop();
				}
				activeSession = startFfmpegSession(
						key,
						asset,
						probeInfo,
						audioIndex,
						sessionDir,
						targetSegment,
						VOD_INTERNAL_PLAYLIST,
						false
				);
				lock.notifyAll();
				needWarmup = true;
			}
		}

		if (needWarmup) {
			waitForSegmentFile(
					key,
					lock,
					sessionDir,
					warmupSegment,
					targetSegment,
					segmentFileName(targetSegment),
					activeSession
			);
		}

		String manifest = buildSyntheticVodPlaylist(
				probeInfo.durationSeconds(), segmentSeconds
		);
		return new ByteArrayResource(manifest.getBytes(StandardCharsets.UTF_8));
	}

	private void ensureVodSegmentAvailable(
			SessionKey key,
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir,
			int segmentIndex,
			String segmentName
	) {
		Path targetSegment = sessionDir.resolve(segmentName);
		Object lock = locks.computeIfAbsent(key, ignored -> new Object());
		ManagedSession activeSession;
		synchronized (lock) {
			if (isReadySegmentFile(targetSegment)) {
				return;
			}

			ManagedSession existing = sessions.get(key);
			boolean coveredByRunning = false;
			if (existing != null && existing.isRunning()) {
				existing.touch();
				coveredByRunning = isSegmentCoveredBy(sessionDir, existing, segmentIndex);
			}

			if (coveredByRunning) {
				activeSession = existing;
			}
			else {
				if (existing != null) {
					existing.markSuperseded();
					existing.stop();
				}
				stopOtherAudioSessionsForMedia(asset.item().id(), audioIndex);
				log.info(
						"Starting on-demand HLS VOD for media {} audio {} seg {}",
						asset.item().id(),
						audioIndex,
						segmentIndex
				);
				activeSession = startFfmpegSession(
						key,
						asset,
						probeInfo,
						audioIndex,
						sessionDir,
						segmentIndex,
						VOD_INTERNAL_PLAYLIST,
						false
				);
				lock.notifyAll();
			}
		}

		waitForSegmentFile(
				key, lock, sessionDir, targetSegment, segmentIndex, segmentName, activeSession
		);
	}

	private boolean isSegmentCoveredBy(Path sessionDir, ManagedSession session, int segmentIndex) {
		if (session == null || !session.isRunning()) {
			return false;
		}
		int startSeg = session.startSegment();
		int frontier = findFrontierSegment(sessionDir, startSeg);
		return segmentIndex >= startSeg && segmentIndex <= frontier + SEEK_LOOKAHEAD_SEGMENTS;
	}

	private int findFrontierSegment(Path sessionDir, int startSegment) {
		int cursor = startSegment;
		while (isReadySegmentFile(sessionDir.resolve(segmentFileName(cursor)))) {
			cursor++;
		}
		return Math.max(startSegment, cursor - 1);
	}

	private Resource resolveConfinedSegment(Path sessionDir, String segmentName) {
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

	boolean useSyntheticVod(MediaProbeInfo probeInfo) {
		return probeInfo != null
				&& probeInfo.durationSeconds() != null
				&& probeInfo.durationSeconds() > 0.0
				&& !commandBuilder.canRemuxVideoDirectly(probeInfo);
	}

	static String buildSyntheticVodPlaylist(double durationSeconds, int segmentSeconds) {
		int count = computeSegmentCount(durationSeconds, segmentSeconds);
		int targetDuration = segmentSeconds + 1;
		StringBuilder sb = new StringBuilder(count * 32 + 160);
		sb.append("#EXTM3U\n");
		sb.append("#EXT-X-VERSION:3\n");
		sb.append("#EXT-X-TARGETDURATION:").append(targetDuration).append('\n');
		sb.append("#EXT-X-MEDIA-SEQUENCE:0\n");
		sb.append("#EXT-X-PLAYLIST-TYPE:VOD\n");
		sb.append("#EXT-X-INDEPENDENT-SEGMENTS\n");

		for (int i = 0; i < count; i++) {
			double segDur;
			if (i < count - 1) {
				segDur = segmentSeconds;
			}
			else {
				double remainder = durationSeconds - ((long) i * segmentSeconds);
				segDur = Math.max(0.1, remainder);
			}
			sb.append("#EXTINF:")
					.append(String.format(Locale.ROOT, "%.6f", segDur))
					.append(",\n")
					.append(segmentFileName(i))
					.append('\n');
		}
		sb.append("#EXT-X-ENDLIST\n");
		return sb.toString();
	}

	static int computeSegmentCount(double durationSeconds, int segmentSeconds) {
		if (durationSeconds <= 0.0 || segmentSeconds <= 0) {
			return 1;
		}
		return Math.max(1, (int) Math.ceil(durationSeconds / segmentSeconds));
	}

	private static String segmentFileName(int index) {
		return String.format(Locale.ROOT, "seg_%05d.ts", index);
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

	private ManagedSession startFfmpegSession(
			SessionKey key,
			MediaAsset asset,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir,
			int startSegment,
			String playlistFileName,
			boolean cleanExistingFiles
	) {
		try {
			Files.createDirectories(sessionDir);
			if (cleanExistingFiles) {
				cleanDirectoryFiles(sessionDir);
			}
			List<String> command = commandBuilder.buildCommand(
					asset.filePath(),
					probeInfo,
					audioIndex,
					sessionDir,
					startSegment,
					playlistFileName
			);
			HlsProcessLauncher.HlsProcessHandle handle = processLauncher.start(command);
			ManagedSession created = ManagedSession.running(
					sessionDir, asset.item().title(), startSegment, handle
			);
			sessions.put(key, created);
			return created;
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

	private void waitForPlaylist(SessionKey key, Path playlistPath, double targetSeconds) {
		long now = System.nanoTime();
		long deadline = now + Duration.ofSeconds(properties.hlsStartupTimeoutSeconds()).toNanos();
		long resumeWaitLimit = now + Duration.ofSeconds(
				Math.min(properties.hlsStartupTimeoutSeconds(), MAX_RESUME_WAIT_SECONDS)
		).toNanos();

		while (System.nanoTime() < deadline) {
			if (isPlaylistReady(playlistPath, targetSeconds)) {
				return;
			}
			if (targetSeconds > 0.0
					&& System.nanoTime() >= resumeWaitLimit
					&& isPlaylistReady(playlistPath, 0.0)) {
				return;
			}
			ManagedSession session = sessions.get(key);
			if (session != null && !session.isRunning()) {
				if (isPlaylistReady(playlistPath, 0.0)) {
					return;
				}
				throw new HlsUnavailableException("FFmpeg exited before generating HLS playlist");
			}
			sleepPoll();
		}

		if (isPlaylistReady(playlistPath, 0.0)) {
			return;
		}

		ManagedSession session = sessions.get(key);
		if (session != null) {
			session.stop();
		}
		throw new HlsUnavailableException("Timed out waiting for HLS playlist generation");
	}

	private void waitForSegmentFile(
			SessionKey key,
			Object lock,
			Path sessionDir,
			Path segmentPath,
			int segmentIndex,
			String segmentName,
			ManagedSession initialSession
	) {
		long deadline = System.nanoTime()
				+ Duration.ofSeconds(properties.hlsStartupTimeoutSeconds()).toNanos();
		ManagedSession tracked = initialSession;

		while (System.nanoTime() < deadline) {
			if (isReadySegmentFile(segmentPath)) {
				return;
			}

			ManagedSession current = sessions.get(key);
			if (current == null || current != tracked || current.isSuperseded()) {
				synchronized (lock) {
					if (isReadySegmentFile(segmentPath)) {
						return;
					}
					current = sessions.get(key);
					if (current != null
							&& !current.isSuperseded()
							&& isSegmentCoveredBy(
									sessionDir, current, segmentIndex
							)) {
						tracked = current;
					}
					else {
						throw new HlsSeekSupersededException(segmentName);
					}
				}
			}

			if (!tracked.isRunning()) {
				if (isReadySegmentFile(segmentPath)) {
					return;
				}
				synchronized (lock) {
					if (isReadySegmentFile(segmentPath)) {
						return;
					}
					ManagedSession latest = sessions.get(key);
					if (tracked.isSuperseded() || (latest != null && latest != tracked)) {
						if (latest != null
								&& !latest.isSuperseded()
								&& isSegmentCoveredBy(
										sessionDir, latest, segmentIndex
								)) {
							tracked = latest;
							continue;
						}
						throw new HlsSeekSupersededException(segmentName);
					}
				}
				throw new HlsSegmentNotFoundException(segmentName);
			}

			waitPoll(key, lock, tracked, deadline);
		}

		if (isReadySegmentFile(segmentPath)) {
			return;
		}
		throw new HlsUnavailableException("Timed out waiting for HLS segment " + segmentName);
	}

	private void waitPoll(SessionKey key, Object lock, ManagedSession tracked, long deadlineNanos) {
		long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
		if (remainingMs <= 0L) {
			return;
		}
		long sleepMs = Math.min(POLL_INTERVAL_MS, remainingMs);
		synchronized (lock) {
			ManagedSession current = sessions.get(key);
			if (current != tracked || tracked.isSuperseded() || !tracked.isRunning()) {
				return;
			}
			try {
				lock.wait(sleepMs);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new HlsUnavailableException("Interrupted while waiting for HLS output");
			}
		}
	}

	private void sleepPoll() {
		try {
			Thread.sleep(POLL_INTERVAL_MS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new HlsUnavailableException("Interrupted while waiting for HLS output");
		}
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
				session.markSuperseded();
				session.stop();
				Object otherLock = locks.get(key);
				if (otherLock != null) {
					synchronized (otherLock) {
						otherLock.notifyAll();
					}
				}
			}
		});
	}

	private boolean isReadySegmentFile(Path segmentPath) {
		try {
			return Files.isRegularFile(segmentPath) && Files.size(segmentPath) > 0L;
		}
		catch (IOException ex) {
			return false;
		}
	}

	private boolean isPlaylistReady(Path playlistPath, double targetSeconds) {
		try {
			if (!Files.isRegularFile(playlistPath) || Files.size(playlistPath) == 0) {
				return false;
			}
			String content = Files.readString(playlistPath);
			if (!content.contains("#EXTINF:")) {
				return false;
			}
			if (targetSeconds <= 0.0 || content.contains("#EXT-X-ENDLIST")) {
				return true;
			}
			return playlistDurationSeconds(content) >= targetSeconds;
		}
		catch (IOException ex) {
			return false;
		}
	}

	static double playlistDurationSeconds(String playlistContent) {
		Matcher matcher = EXTINF_DURATION_PATTERN.matcher(playlistContent);
		double total = 0.0;
		while (matcher.find()) {
			total += Double.parseDouble(matcher.group(1));
		}
		return total;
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
		private final int startSegment;
		private final HlsProcessLauncher.HlsProcessHandle handle;
		private final AtomicReference<Instant> lastAccessed;
		private volatile boolean superseded;

		private ManagedSession(
				Path sessionDir,
				String mediaTitle,
				int startSegment,
				HlsProcessLauncher.HlsProcessHandle handle
		) {
			this.sessionDir = sessionDir;
			this.mediaTitle = mediaTitle;
			this.startSegment = startSegment;
			this.handle = handle;
			this.lastAccessed = new AtomicReference<>(Instant.now());
		}

		private static ManagedSession running(
				Path sessionDir,
				String mediaTitle,
				int startSegment,
				HlsProcessLauncher.HlsProcessHandle handle
		) {
			return new ManagedSession(sessionDir, mediaTitle, startSegment, handle);
		}

		private static ManagedSession completed(Path sessionDir, String mediaTitle) {
			return new ManagedSession(sessionDir, mediaTitle, 0, null);
		}

		private String mediaTitle() {
			return mediaTitle;
		}

		private int startSegment() {
			return startSegment;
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

		private void markSuperseded() {
			this.superseded = true;
		}

		private boolean isSuperseded() {
			return superseded;
		}

		private void stop() {
			if (handle != null) {
				handle.stop();
			}
		}

		private Path sessionDir() {
			return sessionDir;
		}
	}
}
