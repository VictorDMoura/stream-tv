package com.victordmoura.streamtv.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "streamtv.cors")
public record CorsProperties(List<String> allowedOriginPatterns) {
	public CorsProperties {
		allowedOriginPatterns = (allowedOriginPatterns == null || allowedOriginPatterns.isEmpty())
				? List.of("*")
				: List.copyOf(allowedOriginPatterns);
	}
}
