package com.victordmoura.streamtv.preferences;

import java.util.Locale;

import jakarta.validation.constraints.Pattern;

public record UserPreferences(
		@Pattern(regexp = "^(white|yellow|ice|green)$") String subtitleColor,
		@Pattern(regexp = "^(small|medium|large|xlarge)$") String subtitleSize,
		@Pattern(regexp = "^(none|soft|dark|opaque)$") String subtitleBackground,
		@Pattern(regexp = "^(auto|por|eng|jpn|spa)$") String preferredAudioLanguage,
		@Pattern(regexp = "^(auto|off|pt-br|por|eng|spa)$") String preferredSubtitleLanguage,
		@Pattern(regexp = "^(bottom|raised|middle|top)$") String subtitlePosition
) {

	public UserPreferences {
		subtitleColor = normalize(subtitleColor, "white");
		subtitleSize = normalize(subtitleSize, "medium");
		subtitleBackground = normalize(subtitleBackground, "dark");
		preferredAudioLanguage = normalize(preferredAudioLanguage, "auto");
		preferredSubtitleLanguage = normalize(preferredSubtitleLanguage, "auto");
		subtitlePosition = normalize(subtitlePosition, "bottom");
	}

	public static UserPreferences defaults() {
		return new UserPreferences("white", "medium", "dark", "auto", "auto", "bottom");
	}

	private static String normalize(String value, String fallback) {
		return (value == null || value.isBlank()) ? fallback : value.trim().toLowerCase(Locale.ROOT);
	}
}
