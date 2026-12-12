package com.victordmoura.streamtv.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.cache")
public record CacheProperties(
		boolean enabled,
		@Min(1) long maxSizeMb,
		@Min(1) long hlsTtlHours,
		@Min(1) long subtitleTtlHours
) {
	public CacheProperties {
		maxSizeMb = maxSizeMb <= 0 ? 10_240L : maxSizeMb;
		hlsTtlHours = hlsTtlHours <= 0 ? 72L : hlsTtlHours;
		subtitleTtlHours = subtitleTtlHours <= 0 ? 336L : subtitleTtlHours;
	}

	public long maxSizeBytes() {
		return maxSizeMb * 1024L * 1024L;
	}
}
