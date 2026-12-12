package com.victordmoura.streamtv.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "streamtv.monitoring")
public record MonitoringProperties(
		boolean loopbackOnly,
		@Min(5) int activeSessionTtlSeconds,
		@Min(5) int recentEventsLimit
) {
}
