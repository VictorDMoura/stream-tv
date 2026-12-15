package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.victordmoura.streamtv.config.FfmpegProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

@Service
public class PreviewFrameService {

	private static final Logger log = LoggerFactory.getLogger(PreviewFrameService.class);
	private static final Duration EXTRACT_TIMEOUT = Duration.ofSeconds(15);
	private static final int PREVIEW_WIDTH = 960;

	private final FfmpegProperties properties;
	private final ProcessExecutor processExecutor;
	private final HdrToneMapDetector toneMapDetector;
	private final Map<String, Object> locks = new ConcurrentHashMap<>();

	@Autowired
	public PreviewFrameService(
			FfmpegProperties properties,
			ProcessExecutor processExecutor,
			HdrToneMapDetector toneMapDetector
	) {
		this.properties = properties;
		this.processExecutor = processExecutor;
		this.toneMapDetector = toneMapDetector;
	}

	PreviewFrameService(FfmpegProperties properties, ProcessExecutor processExecutor) {
		this(properties, processExecutor, HdrToneMapDetector.fixed(HdrToneMapPlan.zscale()));
	}

	public Resource resolvePreviewFrame(MediaAsset asset, MediaProbeInfo probeInfo) {
		Path target = resolveCachePath(asset);
		if (isReadyFile(target)) {
			return new FileSystemResource(target);
		}

		String lockKey = target.toString();
		Object lock = locks.computeIfAbsent(lockKey, ignored -> new Object());
		synchronized (lock) {
			if (isReadyFile(target)) {
				return new FileSystemResource(target);
			}
			extractFrame(asset, probeInfo, target);
		}

		if (!isReadyFile(target)) {
			throw new PreviewFrameUnavailableException("Unable to generate preview frame");
		}
		return new FileSystemResource(target);
	}

	private void extractFrame(MediaAsset asset, MediaProbeInfo probeInfo, Path target) {
		Path parent = target.getParent();
		try {
			if (parent != null) {
				Files.createDirectories(parent);
			}
		}
		catch (IOException ex) {
			throw new PreviewFrameUnavailableException("Unable to create preview cache directory");
		}

		long seekSeconds = computePreviewOffsetSeconds(probeInfo);
		Path tempTarget = target.resolveSibling(target.getFileName() + ".tmp");
		HdrToneMapPlan toneMapPlan = toneMapDetector.resolvePreviewPlan(probeInfo);
		String filter = HdrToneMapDetector.buildPreviewFilter(toneMapPlan, probeInfo, PREVIEW_WIDTH);

		List<String> command = new ArrayList<>();
		command.add(properties.ffmpegPath());
		command.add("-hide_banner");
		command.add("-loglevel");
		command.add("error");
		command.add("-y");
		HdrToneMapDetector.appendPreInputOptions(command, toneMapPlan);
		command.add("-ss");
		command.add(String.valueOf(seekSeconds));
		command.add("-i");
		command.add(asset.filePath().toString());
		command.add("-frames:v");
		command.add("1");
		command.add("-vf");
		command.add(filter);
		command.add("-q:v");
		command.add("4");
		command.add("-f");
		command.add("image2");
		command.add(tempTarget.toString());

		ProcessExecutor.ProcessResult result = processExecutor.execute(command, EXTRACT_TIMEOUT);
		if (!result.isSuccess() || !isReadyFile(tempTarget)) {
			deleteQuietly(tempTarget);
			log.debug(
					"Preview frame extraction unavailable for {}: exit={} missing={}",
					asset.item().fileName(),
					result.exitCode(),
					result.executableMissing()
			);
			throw new PreviewFrameUnavailableException("Preview frame unavailable for this media");
		}

		try {
			try {
				Files.move(
						tempTarget,
						target,
						StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE
				);
			}
			catch (AtomicMoveNotSupportedException ex) {
				Files.move(tempTarget, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException ex) {
			deleteQuietly(tempTarget);
			throw new PreviewFrameUnavailableException("Unable to store extracted preview frame");
		}
	}

	static long computePreviewOffsetSeconds(MediaProbeInfo probeInfo) {
		if (probeInfo == null || probeInfo.durationSeconds() == null || probeInfo.durationSeconds() <= 0.0) {
			return 10L;
		}
		double duration = probeInfo.durationSeconds();
		if (duration < 20.0) {
			return Math.max(0L, Math.round(duration * 0.25));
		}
		return Math.min(600L, Math.max(15L, Math.round(duration * 0.12)));
	}

	private Path resolveCachePath(MediaAsset asset) {
		Path cacheRoot = properties.cacheDirPath().toAbsolutePath().normalize();
		String safeId = asset.item().id().replaceAll("[^A-Za-z0-9_-]", "_");
		long modMillis = asset.item().lastModified().toEpochMilli();
		return cacheRoot.resolve("previews").resolve(safeId + "-" + modMillis + ".jpg");
	}

	private boolean isReadyFile(Path path) {
		try {
			return Files.isRegularFile(path) && Files.size(path) > 0L;
		}
		catch (IOException ex) {
			return false;
		}
	}

	private void deleteQuietly(Path path) {
		try {
			Files.deleteIfExists(path);
		}
		catch (IOException ignored) {
			// Best-effort cleanup of temp preview
		}
	}
}
