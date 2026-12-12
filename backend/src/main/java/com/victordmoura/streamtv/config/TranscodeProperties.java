package com.victordmoura.streamtv.config;

import java.util.Locale;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.transcode")
public record TranscodeProperties(
		String videoEncoder,
		@Min(0) int maxThreads,
		double readrate,
		@Min(0) int readrateBurstSeconds
) {
	public TranscodeProperties {
		videoEncoder = (videoEncoder == null || videoEncoder.isBlank())
				? "auto"
				: videoEncoder.trim().toLowerCase(Locale.ROOT);
		maxThreads = Math.max(0, maxThreads);
		readrate = readrate < 0.0 ? 0.0 : readrate;
		readrateBurstSeconds = Math.max(0, readrateBurstSeconds);
	}

	public static TranscodeProperties defaults() {
		return new TranscodeProperties("auto", 0, 2.0, 16);
	}

	public int resolvedSoftwareThreads() {
		if (maxThreads > 0) {
			return maxThreads;
		}
		int halfCores = Runtime.getRuntime().availableProcessors() / 2;
		return Math.max(2, Math.min(4, halfCores));
	}
}
