package com.victordmoura.streamtv.preferences;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.victordmoura.streamtv.config.UserStateProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service
public class UserStateService {

	private static final Logger log = LoggerFactory.getLogger(UserStateService.class);
	private static final double COMPLETED_RATIO = 0.95;
	private static final int MAX_PROGRESS_ENTRIES = 500;

	private final UserStateProperties properties;
	private final JsonMapper jsonMapper;
	private final Clock clock;
	private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

	private UserPreferences preferences;
	private Map<String, PlaybackProgress> progressByMediaId;

	@Autowired
	public UserStateService(UserStateProperties properties, JsonMapper jsonMapper) {
		this(properties, jsonMapper, Clock.systemUTC());
	}

	UserStateService(UserStateProperties properties, JsonMapper jsonMapper, Clock clock) {
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
		PersistedState loaded = loadFromDisk();
		this.preferences = loaded.preferences() != null ? loaded.preferences() : UserPreferences.defaults();
		this.progressByMediaId = new LinkedHashMap<>();
		if (loaded.progress() != null) {
			this.progressByMediaId.putAll(loaded.progress());
		}
	}

	public UserPreferences getPreferences() {
		lock.readLock().lock();
		try {
			return preferences;
		}
		finally {
			lock.readLock().unlock();
		}
	}

	public UserPreferences updatePreferences(UserPreferences updated) {
		lock.writeLock().lock();
		try {
			this.preferences = updated != null ? updated : UserPreferences.defaults();
			saveToDisk();
			return this.preferences;
		}
		finally {
			lock.writeLock().unlock();
		}
	}

	public List<PlaybackProgress> listProgress() {
		lock.readLock().lock();
		try {
			return progressByMediaId.values().stream()
					.sorted(Comparator.comparing(
							PlaybackProgress::updatedAt,
							Comparator.nullsLast(Comparator.reverseOrder())
					))
					.toList();
		}
		finally {
			lock.readLock().unlock();
		}
	}

	public Optional<PlaybackProgress> getProgress(String mediaId) {
		if (mediaId == null || mediaId.isBlank()) {
			return Optional.empty();
		}
		lock.readLock().lock();
		try {
			return Optional.ofNullable(progressByMediaId.get(mediaId));
		}
		finally {
			lock.readLock().unlock();
		}
	}

	public PlaybackProgress updateProgress(String mediaId, UpdateProgressRequest request) {
		double safeDuration = Math.max(0.0, request.durationSeconds());
		double safePosition = Math.max(0.0, request.positionSeconds());
		if (safeDuration > 0.0 && safePosition > safeDuration) {
			safePosition = safeDuration;
		}
		boolean completed = safeDuration > 0.0 && (safePosition / safeDuration) >= COMPLETED_RATIO;
		String cleanSubtitle = (request.subtitleId() == null || request.subtitleId().isBlank())
				? null
				: request.subtitleId().trim();
		int rawOffset = request.subtitleOffsetMs() == null ? 0 : request.subtitleOffsetMs();
		int safeOffset = Math.clamp(
				rawOffset,
				-UpdateProgressRequest.MAX_SUBTITLE_OFFSET_MS,
				UpdateProgressRequest.MAX_SUBTITLE_OFFSET_MS
		);

		PlaybackProgress entry = new PlaybackProgress(
				mediaId,
				safePosition,
				safeDuration,
				request.audioIndex(),
				cleanSubtitle,
				safeOffset,
				completed,
				clock.instant()
		);

		lock.writeLock().lock();
		try {
			progressByMediaId.put(mediaId, entry);
			pruneExcessProgress();
			saveToDisk();
			return entry;
		}
		finally {
			lock.writeLock().unlock();
		}
	}

	public void clearProgress(String mediaId) {
		if (mediaId == null || mediaId.isBlank()) {
			return;
		}
		lock.writeLock().lock();
		try {
			if (progressByMediaId.remove(mediaId) != null) {
				saveToDisk();
			}
		}
		finally {
			lock.writeLock().unlock();
		}
	}

	private void pruneExcessProgress() {
		if (progressByMediaId.size() <= MAX_PROGRESS_ENTRIES) {
			return;
		}
		List<String> oldestIds = progressByMediaId.values().stream()
				.sorted(Comparator.comparing(
						PlaybackProgress::updatedAt,
						Comparator.nullsFirst(Comparator.naturalOrder())
				))
				.limit(progressByMediaId.size() - MAX_PROGRESS_ENTRIES)
				.map(PlaybackProgress::mediaId)
				.toList();
		oldestIds.forEach(progressByMediaId::remove);
	}

	private PersistedState loadFromDisk() {
		Path file = properties.stateFilePath();
		if (!Files.isRegularFile(file)) {
			return new PersistedState(UserPreferences.defaults(), Map.of());
		}
		try {
			String raw = Files.readString(file, StandardCharsets.UTF_8);
			if (raw.isBlank()) {
				return new PersistedState(UserPreferences.defaults(), Map.of());
			}
			PersistedState state = jsonMapper.readValue(raw, PersistedState.class);
			return state != null ? state : new PersistedState(UserPreferences.defaults(), Map.of());
		}
		catch (IOException | JacksonException ex) {
			log.warn("Could not read user state file {}; using defaults: {}", file, ex.getMessage());
			return new PersistedState(UserPreferences.defaults(), Map.of());
		}
	}

	private void saveToDisk() {
		Path file = properties.stateFilePath();
		Path parent = file.getParent();
		try {
			if (parent != null) {
				Files.createDirectories(parent);
			}
			PersistedState snapshot = new PersistedState(preferences, Map.copyOf(progressByMediaId));
			String json = jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(snapshot);
			Path tempFile = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tempFile, json, StandardCharsets.UTF_8);
			try {
				Files.move(
						tempFile,
						file,
						StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException ex) {
				Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException | JacksonException ex) {
			log.warn("Failed to persist user state to {}: {}", file, ex.getMessage());
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record PersistedState(UserPreferences preferences, Map<String, PlaybackProgress> progress) {
	}
}
