package com.victordmoura.streamtv.media;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

@Component
public class AssToWebVttConverter {

	private static final Pattern ASS_TIMESTAMP_PATTERN = Pattern.compile(
			"^(\\d+):(\\d{2}):(\\d{2})\\.(\\d{1,3})$"
	);
	private static final Pattern DRAWING_ON_PATTERN = Pattern.compile("\\\\p[1-9](?!\\w)");
	private static final Pattern DRAWING_OFF_PATTERN = Pattern.compile("\\\\p0(?!\\w)");
	private static final Pattern ITALIC_ON_PATTERN = Pattern.compile("\\\\i1(?!\\w)");
	private static final Pattern ITALIC_OFF_PATTERN = Pattern.compile("\\\\i0(?!\\w)");
	private static final Pattern BOLD_ON_PATTERN = Pattern.compile("\\\\b(?:1|[2-9]\\d{2})(?!\\w)");
	private static final Pattern BOLD_OFF_PATTERN = Pattern.compile("\\\\b0(?!\\w)");
	private static final Pattern RAW_VECTOR_PATH_PATTERN = Pattern.compile(
			"^(?:m\\s+)?-?\\d+(?:\\.\\d+)?\\s+-?\\d+(?:\\.\\d+)?"
					+ "(?:\\s+[blmnspc]\\s+(?:-?\\d+(?:\\.\\d+)?\\s*)+)+$",
			Pattern.CASE_INSENSITIVE
	);
	private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");

	private static final long FRAME_MERGE_GAP_MS = 80L;
	private static final long BURST_WINDOW_MS = 200L;
	private static final int MICRO_FRAGMENT_MAX_LENGTH = 3;
	private static final int MICRO_BURST_THRESHOLD = 4;

	public String convert(String assContent) {
		if (assContent == null || assContent.isBlank()) {
			return "WEBVTT\n\n";
		}

		String cleaned = assContent.startsWith("\uFEFF") ? assContent.substring(1) : assContent;
		String normalized = cleaned.replace("\r\n", "\n").replace('\r', '\n');
		String[] lines = normalized.split("\n");

		int startIdx = 1;
		int endIdx = 2;
		int effectIdx = 8;
		int textIdx = 9;
		int columnCount = 10;
		boolean inEvents = false;

		List<AssCue> parsed = new ArrayList<>();
		for (String rawLine : lines) {
			String trimmed = rawLine.trim();
			if (trimmed.isEmpty() || trimmed.startsWith(";")) {
				continue;
			}
			if (trimmed.startsWith("[")) {
				inEvents = "[events]".equalsIgnoreCase(trimmed);
				continue;
			}
			if (!inEvents) {
				continue;
			}
			if (trimmed.regionMatches(true, 0, "Format:", 0, 7)) {
				String[] cols = trimmed.substring(7).split(",");
				columnCount = cols.length;
				for (int i = 0; i < cols.length; i++) {
					String col = cols[i].trim().toLowerCase(Locale.ROOT);
					switch (col) {
						case "start" -> startIdx = i;
						case "end" -> endIdx = i;
						case "effect" -> effectIdx = i;
						case "text" -> textIdx = i;
						default -> {
							// Ignore unused ASS columns
						}
					}
				}
				continue;
			}
			if (!trimmed.regionMatches(true, 0, "Dialogue:", 0, 9)) {
				continue;
			}

			String payload = trimmed.substring(9).trim();
			String[] fields = payload.split(",", columnCount);
			if (fields.length <= textIdx || fields.length <= Math.max(startIdx, endIdx)) {
				continue;
			}

			long startMs = parseTimestampMs(fields[startIdx].trim());
			long endMs = parseTimestampMs(fields[endIdx].trim());
			if (startMs < 0L || endMs <= startMs) {
				continue;
			}

			String effect = effectIdx < fields.length ? fields[effectIdx].trim() : "";
			String rawText = fields[textIdx];
			String vttText = sanitizeAssText(rawText);
			if (vttText.isEmpty()) {
				continue;
			}

			String plainText = stripTags(vttText).trim();
			if (plainText.isEmpty() || RAW_VECTOR_PATH_PATTERN.matcher(plainText).matches()) {
				continue;
			}

			boolean fxEffect = "fx".equalsIgnoreCase(effect) || "karaoke".equalsIgnoreCase(effect);
			parsed.add(new AssCue(startMs, endMs, vttText, plainText, fxEffect));
		}

		List<AssCue> compact = compactAndFilterCues(parsed);
		StringBuilder out = new StringBuilder("WEBVTT\n\n");
		for (AssCue cue : compact) {
			out.append(formatVttTimestamp(cue.startMs()))
					.append(" --> ")
					.append(formatVttTimestamp(cue.endMs()))
					.append('\n')
					.append(cue.vttText())
					.append("\n\n");
		}
		return out.toString();
	}

	private List<AssCue> compactAndFilterCues(List<AssCue> parsed) {
		if (parsed.isEmpty()) {
			return List.of();
		}

		List<AssCue> sorted = new ArrayList<>(parsed);
		sorted.sort(Comparator.comparingLong(AssCue::startMs).thenComparingLong(AssCue::endMs));

		// Step 1: Drop exact duplicates (e.g., multi-layer outline/shadow/glow copies)
		Set<String> exactSeen = new LinkedHashSet<>();
		List<AssCue> deduped = new ArrayList<>(sorted.size());
		for (AssCue cue : sorted) {
			String key = cue.startMs() + "|" + cue.endMs() + "|" + cue.plainText();
			if (exactSeen.add(key)) {
				deduped.add(cue);
			}
		}

		// Step 2: Merge contiguous/overlapping identical text (24fps animated moving signs)
		List<AssCue> merged = new ArrayList<>(deduped.size());
		for (AssCue cue : deduped) {
			int mergeTarget = findMergeableIndex(merged, cue);
			if (mergeTarget >= 0) {
				AssCue prev = merged.get(mergeTarget);
				merged.set(mergeTarget, new AssCue(
						prev.startMs(),
						Math.max(prev.endMs(), cue.endMs()),
						prev.vttText(),
						prev.plainText(),
						prev.fxEffect() && cue.fxEffect()
				));
			}
			else {
				merged.add(cue);
			}
		}

		// Step 3: Drop per-character / per-syllable karaoke & particle bursts
		List<AssCue> filtered = new ArrayList<>(merged.size());
		for (int i = 0; i < merged.size(); i++) {
			AssCue cue = merged.get(i);
			if (isMicroFragment(cue)
					&& countOverlappingMicroFragments(merged, i) >= MICRO_BURST_THRESHOLD) {
				continue;
			}
			filtered.add(cue);
		}
		return filtered;
	}

	private int findMergeableIndex(List<AssCue> merged, AssCue candidate) {
		for (int i = merged.size() - 1; i >= 0; i--) {
			AssCue existing = merged.get(i);
			if (existing.startMs() < candidate.startMs() - 60_000L) {
				break;
			}
			if (existing.plainText().equals(candidate.plainText())
					&& existing.endMs() + FRAME_MERGE_GAP_MS >= candidate.startMs()) {
				return i;
			}
		}
		return -1;
	}

	private boolean isMicroFragment(AssCue cue) {
		if (cue.fxEffect()) {
			return true;
		}
		return cue.plainText().codePointCount(0, cue.plainText().length()) <= MICRO_FRAGMENT_MAX_LENGTH;
	}

	private int countOverlappingMicroFragments(List<AssCue> cues, int index) {
		AssCue target = cues.get(index);
		long windowStart = target.startMs() - BURST_WINDOW_MS;
		long windowEnd = target.endMs() + BURST_WINDOW_MS;
		int count = 0;

		for (int i = index - 1; i >= 0; i--) {
			AssCue other = cues.get(i);
			if (other.startMs() < windowStart && other.endMs() < windowStart) {
				if (target.startMs() - other.startMs() > 15_000L) {
					break;
				}
				continue;
			}
			if (isMicroFragment(other) && other.endMs() >= windowStart && other.startMs() <= windowEnd) {
				count++;
				if (count >= MICRO_BURST_THRESHOLD) {
					return count;
				}
			}
		}

		for (int i = index + 1; i < cues.size(); i++) {
			AssCue other = cues.get(i);
			if (other.startMs() > windowEnd) {
				break;
			}
			if (isMicroFragment(other) && other.endMs() >= windowStart) {
				count++;
				if (count >= MICRO_BURST_THRESHOLD) {
					return count;
				}
			}
		}
		return count;
	}

	static String sanitizeAssText(String rawText) {
		if (rawText == null || rawText.isEmpty()) {
			return "";
		}
		StringBuilder sb = new StringBuilder(rawText.length());
		boolean drawingMode = false;
		boolean italicOpen = false;
		boolean boldOpen = false;
		int len = rawText.length();
		int i = 0;

		while (i < len) {
			char ch = rawText.charAt(i);
			if (ch == '{') {
				int close = rawText.indexOf('}', i + 1);
				if (close < 0) {
					break;
				}
				String tagBlock = rawText.substring(i + 1, close);
				if (DRAWING_ON_PATTERN.matcher(tagBlock).find()) {
					drawingMode = true;
				}
				else if (DRAWING_OFF_PATTERN.matcher(tagBlock).find()) {
					drawingMode = false;
				}
				if (!drawingMode) {
					if (ITALIC_ON_PATTERN.matcher(tagBlock).find() && !italicOpen) {
						sb.append("<i>");
						italicOpen = true;
					}
					else if (ITALIC_OFF_PATTERN.matcher(tagBlock).find() && italicOpen) {
						sb.append("</i>");
						italicOpen = false;
					}
					if (BOLD_ON_PATTERN.matcher(tagBlock).find() && !boldOpen) {
						sb.append("<b>");
						boldOpen = true;
					}
					else if (BOLD_OFF_PATTERN.matcher(tagBlock).find() && boldOpen) {
						sb.append("</b>");
						boldOpen = false;
					}
				}
				i = close + 1;
				continue;
			}

			if (drawingMode) {
				i++;
				continue;
			}

			if (ch == '\\' && i + 1 < len) {
				char next = rawText.charAt(i + 1);
				if (next == 'N' || next == 'n') {
					sb.append('\n');
					i += 2;
					continue;
				}
				if (next == 'h') {
					sb.append(' ');
					i += 2;
					continue;
				}
			}

			if (ch == '<') {
				sb.append("&lt;");
			}
			else if (ch == '>') {
				sb.append("&gt;");
			}
			else {
				sb.append(ch);
			}
			i++;
		}

		if (boldOpen) {
			sb.append("</b>");
		}
		if (italicOpen) {
			sb.append("</i>");
		}

		return cleanWhitespaceLines(sb.toString());
	}

	private static String cleanWhitespaceLines(String input) {
		String[] rawLines = input.split("\n");
		List<String> kept = new ArrayList<>(rawLines.length);
		for (String line : rawLines) {
			String trimmed = line.trim();
			if (!stripTags(trimmed).trim().isEmpty()) {
				kept.add(trimmed);
			}
		}
		return String.join("\n", kept);
	}

	private static String stripTags(String text) {
		return HTML_TAG_PATTERN.matcher(text).replaceAll("");
	}

	static long parseTimestampMs(String raw) {
		Matcher matcher = ASS_TIMESTAMP_PATTERN.matcher(raw);
		if (!matcher.matches()) {
			return -1L;
		}
		long hours = Long.parseLong(matcher.group(1));
		long minutes = Long.parseLong(matcher.group(2));
		long seconds = Long.parseLong(matcher.group(3));
		String frac = matcher.group(4);
		long millis;
		if (frac.length() == 1) {
			millis = Long.parseLong(frac) * 100L;
		}
		else if (frac.length() == 2) {
			millis = Long.parseLong(frac) * 10L;
		}
		else {
			millis = Long.parseLong(frac);
		}
		return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis;
	}

	static String formatVttTimestamp(long totalMs) {
		long clamped = Math.max(0L, totalMs);
		long hours = clamped / 3_600_000L;
		long minutes = (clamped % 3_600_000L) / 60_000L;
		long seconds = (clamped % 60_000L) / 1000L;
		long millis = clamped % 1000L;
		return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis);
	}

	private record AssCue(
			long startMs,
			long endMs,
			String vttText,
			String plainText,
			boolean fxEffect
	) {
	}
}
