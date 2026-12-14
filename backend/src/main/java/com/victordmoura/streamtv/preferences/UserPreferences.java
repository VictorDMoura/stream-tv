package com.victordmoura.streamtv.preferences;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UserPreferences(
		@Pattern(regexp = "^(white|yellow|ice|green)$") String subtitleColor,
		@Pattern(regexp = "^(small|medium|large|xlarge)$") String subtitleSize,
		@Pattern(regexp = "^(none|soft|dark|opaque)$") String subtitleBackground,
		@Pattern(regexp = "^(auto|por|eng|jpn|spa)$") String preferredAudioLanguage,
		@Pattern(regexp = "^(auto|off|pt-br|por|eng|spa)$") String preferredSubtitleLanguage,
		@Min(UserPreferences.MIN_SUBTITLE_VERTICAL_POSITION)
		@Max(UserPreferences.MAX_SUBTITLE_VERTICAL_POSITION)
		Integer subtitleVerticalPosition
) {

	public static final int MIN_SUBTITLE_VERTICAL_POSITION = 2;
	public static final int MAX_SUBTITLE_VERTICAL_POSITION = 88;
	public static final int DEFAULT_SUBTITLE_VERTICAL_POSITION = 8;

	public UserPreferences {
		subtitleColor = normalize(subtitleColor, "white");
		subtitleSize = normalize(subtitleSize, "medium");
		subtitleBackground = normalize(subtitleBackground, "dark");
		preferredAudioLanguage = normalize(preferredAudioLanguage, "auto");
		preferredSubtitleLanguage = normalize(preferredSubtitleLanguage, "auto");
		subtitleVerticalPosition = subtitleVerticalPosition == null
				? DEFAULT_SUBTITLE_VERTICAL_POSITION
				: subtitleVerticalPosition;
	}

	public static UserPreferences defaults() {
		return new UserPreferences(
				"white", "medium", "dark", "auto", "auto", DEFAULT_SUBTITLE_VERTICAL_POSITION
		);
	}

	private static String normalize(String value, String fallback) {
		return (value == null || value.isBlank()) ? fallback : value.trim().toLowerCase(Locale.ROOT);
	}
}
