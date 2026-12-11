package com.victordmoura.streamtv.media;

import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

@Component
public class SrtToWebVttConverter {

	private static final Pattern SRT_TIMESTAMP_LINE = Pattern.compile(
			"^(\\d{2}:\\d{2}:\\d{2}),(\\d{3}\\s*-->\\s*\\d{2}:\\d{2}:\\d{2}),(\\d{3}.*)$"
	);

	public String convert(String srtContent) {
		if (srtContent == null) {
			return "WEBVTT\n\n";
		}
		String cleaned = srtContent.startsWith("\uFEFF") ? srtContent.substring(1) : srtContent;
		String normalized = cleaned.replace("\r\n", "\n").replace('\r', '\n');

		StringBuilder builder = new StringBuilder("WEBVTT\n\n");
		String[] lines = normalized.split("\n", -1);

		for (int i = 0; i < lines.length; i++) {
			String line = lines[i];
			String trimmed = line.trim();
			if (isSequenceNumberBeforeTimestamp(trimmed, lines, i)) {
				continue;
			}
			String converted = SRT_TIMESTAMP_LINE.matcher(line).replaceFirst("$1.$2.$3");
			builder.append(converted);
			if (i < lines.length - 1) {
				builder.append('\n');
			}
		}

		return builder.toString();
	}

	private boolean isSequenceNumberBeforeTimestamp(String trimmed, String[] lines, int index) {
		if (trimmed.isEmpty() || index + 1 >= lines.length) {
			return false;
		}
		for (int i = 0; i < trimmed.length(); i++) {
			if (!Character.isDigit(trimmed.charAt(i))) {
				return false;
			}
		}
		return SRT_TIMESTAMP_LINE.matcher(lines[index + 1]).matches();
	}
}
