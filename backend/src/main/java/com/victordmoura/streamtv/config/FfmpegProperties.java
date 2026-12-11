package com.victordmoura.streamtv.config;

import java.nio.file.Path;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.ffmpeg")
public record FfmpegProperties(
		@NotBlank String ffmpegPath,
		@NotBlank String ffprobePath,
		@NotBlank String cacheDir,
		@Min(1) long probeTimeoutSeconds,
		@Min(1) long subtitleTimeoutSeconds,
		@Min(2) int hlsSegmentSeconds,
		@Min(1) long hlsStartupTimeoutSeconds,
		@Min(1) long hlsSessionIdleMinutes
) {
	public FfmpegProperties {
		ffmpegPath = (ffmpegPath == null || ffmpegPath.isBlank()) ? "ffmpeg" : ffmpegPath;
		ffprobePath = (ffprobePath == null || ffprobePath.isBlank()) ? "ffprobe" : ffprobePath;
		cacheDir = (cacheDir == null || cacheDir.isBlank()) ? "../cache" : cacheDir;
		probeTimeoutSeconds = probeTimeoutSeconds <= 0 ? 15L : probeTimeoutSeconds;
		subtitleTimeoutSeconds = subtitleTimeoutSeconds <= 0 ? 60L : subtitleTimeoutSeconds;
		hlsSegmentSeconds = hlsSegmentSeconds < 2 ? 4 : hlsSegmentSeconds;
		hlsStartupTimeoutSeconds = hlsStartupTimeoutSeconds <= 0 ? 20L : hlsStartupTimeoutSeconds;
		hlsSessionIdleMinutes = hlsSessionIdleMinutes <= 0 ? 30L : hlsSessionIdleMinutes;
	}

	public Path cacheDirPath() {
		return Path.of(cacheDir);
	}
}
