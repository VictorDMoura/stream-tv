package com.victordmoura.streamtv.media;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.victordmoura.streamtv.config.FfmpegProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MediaProbeService {

	private static final Logger log = LoggerFactory.getLogger(MediaProbeService.class);

	private static final Set<String> TEXT_SUBTITLE_CODECS = Set.of(
			"subrip", "srt", "ass", "ssa", "webvtt", "mov_text", "text", "ttml"
	);

	private final FfmpegProperties properties;
	private final ProcessExecutor processExecutor;
	private final JsonMapper jsonMapper;
	private final Map<ProbeCacheKey, MediaProbeInfo> cache = new ConcurrentHashMap<>();

	public MediaProbeService(
			FfmpegProperties properties,
			ProcessExecutor processExecutor,
			JsonMapper jsonMapper
	) {
		this.properties = properties;
		this.processExecutor = processExecutor;
		this.jsonMapper = jsonMapper;
	}

	public MediaProbeInfo probe(MediaAsset asset) {
		MediaItem item = asset.item();
		ProbeCacheKey cacheKey = new ProbeCacheKey(
				asset.filePath(),
				item.sizeBytes(),
				item.lastModified().toEpochMilli()
		);
		return cache.computeIfAbsent(cacheKey, ignored -> executeProbe(asset.filePath()));
	}

	private MediaProbeInfo executeProbe(Path filePath) {
		List<String> command = List.of(
				properties.ffprobePath(),
				"-v", "quiet",
				"-print_format", "json",
				"-show_format",
				"-show_streams",
				filePath.toString()
		);

		ProcessExecutor.ProcessResult result = processExecutor.execute(
				command,
				Duration.ofSeconds(properties.probeTimeoutSeconds())
		);

		if (result.executableMissing()) {
			log.warn(
					"ffprobe executable '{}' not available; returning basic metadata",
					properties.ffprobePath()
			);
			return MediaProbeInfo.empty();
		}
		if (result.timedOut()) {
			log.warn("ffprobe timed out probing {}", filePath.getFileName());
			return MediaProbeInfo.empty();
		}
		if (!result.isSuccess()) {
			log.warn("ffprobe exited with code {} for {}", result.exitCode(), filePath.getFileName());
			return MediaProbeInfo.empty();
		}

		return parseProbeOutput(result.stdout(), filePath);
	}

	MediaProbeInfo parseProbeOutput(String json, Path filePath) {
		if (json == null || json.isBlank()) {
			return MediaProbeInfo.empty();
		}
		FfprobeOutput output;
		try {
			output = jsonMapper.readValue(json, FfprobeOutput.class);
		}
		catch (JacksonException ex) {
			log.warn("Failed to parse ffprobe JSON for {}: {}", filePath.getFileName(), ex.getMessage());
			return MediaProbeInfo.empty();
		}

		Double durationSeconds = parseDuration(output.format() != null ? output.format().duration() : null);
		Integer width = null;
		Integer height = null;
		String videoCodec = null;
		String pixelFormat = null;
		String colorTransfer = null;
		String colorPrimaries = null;
		String colorSpace = null;
		boolean dolbyVision = false;
		List<AudioTrack> audioTracks = new ArrayList<>();
		List<SubtitleTrack> embeddedSubtitles = new ArrayList<>();

		List<FfprobeStream> streams = output.streams() != null ? output.streams() : List.of();
		int audioOrdinal = 0;
		int subtitleOrdinal = 0;

		for (FfprobeStream stream : streams) {
			String type = stream.codecType() != null ? stream.codecType().toLowerCase(Locale.ROOT) : "";
			boolean isDefault = stream.disposition() != null && stream.disposition().defaultFlag() == 1;
			boolean isAttachedPic = stream.disposition() != null && stream.disposition().attachedPic() == 1;

			if ("video".equals(type) && !isAttachedPic && videoCodec == null) {
				videoCodec = stream.codecName();
				width = stream.width();
				height = stream.height();
				pixelFormat = stream.pixFmt();
				colorTransfer = normalizeColorToken(stream.colorTransfer());
				colorPrimaries = normalizeColorToken(stream.colorPrimaries());
				colorSpace = normalizeColorToken(stream.colorSpace());
				dolbyVision = hasDolbyVisionSideData(stream.sideDataList());
				if (durationSeconds == null) {
					durationSeconds = extractStreamDuration(stream);
				}
			}
			else if ("audio".equals(type)) {
				if (durationSeconds == null) {
					durationSeconds = extractStreamDuration(stream);
				}
				String language = tagValue(stream.tags(), "language");
				String title = tagValue(stream.tags(), "title");
				audioTracks.add(new AudioTrack(
						stream.index(),
						audioOrdinal++,
						stream.codecName(),
						language,
						title,
						stream.channels(),
						isDefault
				));
			}
			else if ("subtitle".equals(type)) {
				String codec = stream.codecName() != null
						? stream.codecName().toLowerCase(Locale.ROOT)
						: "";
				String language = tagValue(stream.tags(), "language");
				String title = tagValue(stream.tags(), "title");
				boolean textBased = TEXT_SUBTITLE_CODECS.contains(codec);
				String label = buildSubtitleLabel(title, language, subtitleOrdinal + 1, textBased);
				embeddedSubtitles.add(new SubtitleTrack(
						"emb-" + subtitleOrdinal,
						SubtitleSource.EMBEDDED,
						stream.index(),
						codec,
						language,
						label,
						textBased,
						isDefault
				));
				subtitleOrdinal++;
			}
		}

		return new MediaProbeInfo(
				durationSeconds,
				width,
				height,
				videoCodec,
				pixelFormat,
				colorTransfer,
				colorPrimaries,
				colorSpace,
				dolbyVision,
				audioTracks,
				embeddedSubtitles
		);
	}

	private String normalizeColorToken(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String trimmed = value.trim().toLowerCase(Locale.ROOT);
		return "unknown".equals(trimmed) || "reserved".equals(trimmed) ? null : trimmed;
	}

	private boolean hasDolbyVisionSideData(List<FfprobeSideData> sideDataList) {
		if (sideDataList == null || sideDataList.isEmpty()) {
			return false;
		}
		for (FfprobeSideData entry : sideDataList) {
			if (entry == null || entry.sideDataType() == null) {
				continue;
			}
			String lower = entry.sideDataType().toLowerCase(Locale.ROOT);
			if (lower.contains("dovi") || lower.contains("dolby vision")) {
				return true;
			}
		}
		return false;
	}

	private Double extractStreamDuration(FfprobeStream stream) {
		Double direct = parseDuration(stream.duration());
		if (direct != null) {
			return direct;
		}
		if (stream.tags() == null || stream.tags().isEmpty()) {
			return null;
		}
		for (Map.Entry<String, String> entry : stream.tags().entrySet()) {
			String key = entry.getKey();
			if (key != null && (key.equalsIgnoreCase("DURATION")
					|| key.toUpperCase(Locale.ROOT).startsWith("DURATION-"))) {
				Double parsed = parseDuration(entry.getValue());
				if (parsed != null) {
					return parsed;
				}
			}
		}
		return null;
	}

	private Double parseDuration(String rawDuration) {
		if (rawDuration == null || rawDuration.isBlank()) {
			return null;
		}
		String trimmed = rawDuration.trim();
		if (trimmed.contains(":")) {
			return parseClockDuration(trimmed);
		}
		try {
			double value = Double.parseDouble(trimmed);
			return Double.isFinite(value) && value >= 0 ? value : null;
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private Double parseClockDuration(String value) {
		String[] parts = value.split(":");
		if (parts.length != 3) {
			return null;
		}
		try {
			double hours = Double.parseDouble(parts[0]);
			double minutes = Double.parseDouble(parts[1]);
			double seconds = Double.parseDouble(parts[2]);
			double total = (hours * 3600.0) + (minutes * 60.0) + seconds;
			return Double.isFinite(total) && total >= 0 ? total : null;
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private String tagValue(Map<String, String> tags, String key) {
		if (tags == null || tags.isEmpty()) {
			return null;
		}
		for (Map.Entry<String, String> entry : tags.entrySet()) {
			if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
				String value = entry.getValue();
				return (value == null || value.isBlank()) ? null : value.trim();
			}
		}
		return null;
	}

	private String buildSubtitleLabel(String title, String language, int ordinal, boolean textBased) {
		String base;
		if (title != null && language != null) {
			base = title + " (" + language.toUpperCase(Locale.ROOT) + ")";
		}
		else if (title != null) {
			base = title;
		}
		else if (language != null) {
			base = language.toUpperCase(Locale.ROOT);
		}
		else {
			base = "Faixa " + ordinal;
		}
		return textBased ? base : base + " [imagem]";
	}

	private record ProbeCacheKey(Path filePath, long sizeBytes, long lastModifiedMillis) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record FfprobeOutput(FfprobeFormat format, List<FfprobeStream> streams) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record FfprobeFormat(String duration) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record FfprobeStream(
			int index,
			@JsonProperty("codec_type") String codecType,
			@JsonProperty("codec_name") String codecName,
			Integer width,
			Integer height,
			@JsonProperty("pix_fmt") String pixFmt,
			@JsonProperty("color_transfer") String colorTransfer,
			@JsonProperty("color_primaries") String colorPrimaries,
			@JsonProperty("color_space") String colorSpace,
			@JsonProperty("side_data_list") List<FfprobeSideData> sideDataList,
			Integer channels,
			String duration,
			FfprobeDisposition disposition,
			Map<String, String> tags
	) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record FfprobeSideData(
			@JsonProperty("side_data_type") String sideDataType
	) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record FfprobeDisposition(
			@JsonProperty("default") int defaultFlag,
			@JsonProperty("attached_pic") int attachedPic
	) {
	}
}
