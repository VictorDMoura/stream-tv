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
		@Min(1) long subtitleTimeoutSeconds
) {
	public FfmpegProperties {
		ffmpegPath = (ffmpegPath == null || ffmpegPath.isBlank()) ? "ffmpeg" : ffmpegPath;
		ffprobePath = (ffprobePath == null || ffprobePath.isBlank()) ? "ffprobe" : ffprobePath;
		cacheDir = (cacheDir == null || cacheDir.isBlank()) ? "../cache" : cacheDir;
		probeTimeoutSeconds = probeTimeoutSeconds <= 0 ? 15L : probeTimeoutSeconds;
		subtitleTimeoutSeconds = subtitleTimeoutSeconds <= 0 ? 60L : subtitleTimeoutSeconds;
	}

	public Path cacheDirPath() {
		return Path.of(cacheDir);
	}
}
