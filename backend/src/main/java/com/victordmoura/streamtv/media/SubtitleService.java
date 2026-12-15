package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.MediaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

@Service
public class SubtitleService {

	private static final Logger log = LoggerFactory.getLogger(SubtitleService.class);
	private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

	private final MediaProperties mediaProperties;
	private final FfmpegProperties ffmpegProperties;
	private final PathSecurityValidator pathSecurityValidator;
	private final ProcessExecutor processExecutor;
	private final SrtToWebVttConverter srtToWebVttConverter;
	private final AssToWebVttConverter assToWebVttConverter;

	@Autowired
	public SubtitleService(
			MediaProperties mediaProperties,
			FfmpegProperties ffmpegProperties,
			PathSecurityValidator pathSecurityValidator,
			ProcessExecutor processExecutor,
			SrtToWebVttConverter srtToWebVttConverter,
			AssToWebVttConverter assToWebVttConverter
	) {
		this.mediaProperties = mediaProperties;
		this.ffmpegProperties = ffmpegProperties;
		this.pathSecurityValidator = pathSecurityValidator;
		this.processExecutor = processExecutor;
		this.srtToWebVttConverter = srtToWebVttConverter;
		this.assToWebVttConverter = assToWebVttConverter;
	}

	SubtitleService(
			MediaProperties mediaProperties,
			FfmpegProperties ffmpegProperties,
			PathSecurityValidator pathSecurityValidator,
			ProcessExecutor processExecutor,
			SrtToWebVttConverter srtToWebVttConverter
	) {
		this(
				mediaProperties,
				ffmpegProperties,
				pathSecurityValidator,
				processExecutor,
				srtToWebVttConverter,
				new AssToWebVttConverter()
		);
	}

	public List<SubtitleTrack> listSubtitles(MediaAsset asset, MediaProbeInfo probeInfo) {
		List<SubtitleTrack> all = new ArrayList<>();
		discoverExternalSubtitles(asset).values().stream()
				.map(ExternalSubtitle::track)
				.sorted(Comparator.comparing(SubtitleTrack::label, String.CASE_INSENSITIVE_ORDER))
				.forEach(all::add);
		all.addAll(probeInfo.embeddedSubtitles());
		return List.copyOf(all);
	}

	public Resource resolveWebVtt(MediaAsset asset, MediaProbeInfo probeInfo, String trackId) {
		if (trackId == null || trackId.isBlank()) {
			throw new SubtitleNotFoundException("");
		}

		Map<String, ExternalSubtitle> externals = discoverExternalSubtitles(asset);
		ExternalSubtitle external = externals.get(trackId);
		if (external != null) {
			return serveExternalSubtitle(asset, external);
		}

		SubtitleTrack embedded = probeInfo.embeddedSubtitles().stream()
				.filter(track -> track.id().equals(trackId))
				.findFirst()
				.orElseThrow(() -> new SubtitleNotFoundException(trackId));

		if (!embedded.textBased() || embedded.streamIndex() == null) {
			throw new SubtitleUnavailableException(
					"Subtitle track is image-based and cannot be converted to WebVTT"
			);
		}

		return extractAndCacheEmbeddedSubtitle(asset, embedded);
	}

	private Resource serveExternalSubtitle(MediaAsset asset, ExternalSubtitle external) {
		List<Path> realRoots = resolveConfiguredRoots();
		if (!pathSecurityValidator.isWithinAnyRoot(external.filePath(), realRoots)) {
			throw new SubtitleNotFoundException(external.track().id());
		}

		if ("webvtt".equals(external.track().codec())) {
			return new FileSystemResource(external.filePath());
		}

		boolean isAss = isAssCodec(external.track().codec());
		Path cachedVtt = resolveSubtitleCachePath(
				asset.item().id(),
				external.track().id(),
				resolveLastModifiedMillis(external.filePath()),
				isAss ? "-assv1" : ""
		);
		if (Files.isRegularFile(cachedVtt)) {
			return new FileSystemResource(cachedVtt);
		}

		try {
			String rawContent = readSubtitleText(external.filePath());
			String vttContent = isAss
					? assToWebVttConverter.convert(rawContent)
					: srtToWebVttConverter.convert(rawContent);
			writeCacheAtomically(cachedVtt, vttContent);
			return new FileSystemResource(cachedVtt);
		}
		catch (IOException ex) {
			log.warn(
					"Failed to convert external subtitle {}: {}",
					external.filePath(),
					ex.getMessage()
			);
			throw new SubtitleUnavailableException("Failed to prepare external subtitle track");
		}
	}

	private Resource extractAndCacheEmbeddedSubtitle(MediaAsset asset, SubtitleTrack track) {
		boolean isAss = isAssCodec(track.codec());
		Path cachedVtt = resolveSubtitleCachePath(
				asset.item().id(),
				track.id(),
				asset.item().lastModified().toEpochMilli(),
				isAss ? "-assv1" : ""
		);
		if (Files.isRegularFile(cachedVtt)) {
			return new FileSystemResource(cachedVtt);
		}

		Path tempOutput = null;
		try {
			Path parentDir = cachedVtt.getParent();
			Files.createDirectories(parentDir);
			String tempSuffix = isAss ? ".ass.tmp" : ".vtt.tmp";
			String outputFormat = isAss ? "ass" : "webvtt";
			tempOutput = Files.createTempFile(parentDir, track.id() + "-", tempSuffix);

			List<String> command = List.of(
					ffmpegProperties.ffmpegPath(),
					"-v", "error",
					"-y",
					"-i", asset.filePath().toString(),
					"-map", "0:" + track.streamIndex(),
					"-f", outputFormat,
					tempOutput.toString()
			);

			ProcessExecutor.ProcessResult result = processExecutor.execute(
					command,
					Duration.ofSeconds(ffmpegProperties.subtitleTimeoutSeconds())
			);

			boolean missingOutput = !Files.isRegularFile(tempOutput) || Files.size(tempOutput) == 0;
			if (!result.isSuccess() || missingOutput) {
				log.warn(
						"ffmpeg subtitle extraction failed for {} track {}: "
								+ "code={}, timedOut={}, missing={}",
						asset.item().fileName(),
						track.id(),
						result.exitCode(),
						result.timedOut(),
						result.executableMissing()
				);
				throw new SubtitleUnavailableException("Failed to extract embedded subtitle track");
			}

			if (isAss) {
				String assText = readSubtitleText(tempOutput);
				String cleanVtt = assToWebVttConverter.convert(assText);
				writeCacheAtomically(cachedVtt, cleanVtt);
			}
			else {
				Files.move(tempOutput, cachedVtt, StandardCopyOption.REPLACE_EXISTING);
				tempOutput = null;
			}
			return new FileSystemResource(cachedVtt);
		}
		catch (IOException ex) {
			log.warn("I/O error extracting subtitle track {}: {}", track.id(), ex.getMessage());
			throw new SubtitleUnavailableException("Failed to extract embedded subtitle track");
		}
		finally {
			deleteQuietly(tempOutput);
		}
	}

	private boolean isAssCodec(String codec) {
		return "ass".equalsIgnoreCase(codec) || "ssa".equalsIgnoreCase(codec);
	}

	private Map<String, ExternalSubtitle> discoverExternalSubtitles(MediaAsset asset) {
		Path videoDir = asset.filePath().getParent();
		if (videoDir == null || !Files.isDirectory(videoDir)) {
			return Map.of();
		}

		List<Path> realRoots = resolveConfiguredRoots();
		Optional<Path> containingRoot = realRoots.stream()
				.filter(asset.filePath()::startsWith)
				.findFirst();
		if (containingRoot.isEmpty()) {
			return Map.of();
		}
		Path realRoot = containingRoot.get();
		String videoBaseName = stripExtension(asset.filePath().getFileName().toString());
		Map<String, ExternalSubtitle> found = new LinkedHashMap<>();

		try (Stream<Path> siblings = Files.list(videoDir)) {
			siblings.filter(Files::isRegularFile).forEach(candidate -> {
				Optional<Path> confined = pathSecurityValidator.resolveConfinedFile(
						realRoot, candidate
				);
				if (confined.isEmpty()) {
					return;
				}
				Path realSubtitle = confined.get();
				String fileName = realSubtitle.getFileName().toString();
				String ext = extractExtension(fileName);
				if (!"srt".equals(ext)
						&& !"vtt".equals(ext)
						&& !"ass".equals(ext)
						&& !"ssa".equals(ext)) {
					return;
				}
				String subBase = stripExtension(fileName);
				if (!matchesVideoBase(videoBaseName, subBase)) {
					return;
				}

				String language = extractExternalLanguage(videoBaseName, subBase);
				String label = buildExternalLabel(language, ext);
				String codec = switch (ext) {
					case "vtt" -> "webvtt";
					case "ass" -> "ass";
					case "ssa" -> "ssa";
					default -> "subrip";
				};
				String relative = realRoot.relativize(realSubtitle).toString().replace('\\', '/');
				String id = generateExternalId(relative);

				SubtitleTrack track = new SubtitleTrack(
						id,
						SubtitleSource.EXTERNAL,
						null,
						codec,
						language,
						label,
						true,
						false
				);
				found.put(id, new ExternalSubtitle(track, realSubtitle));
			});
		}
		catch (IOException ex) {
			log.debug("Failed to scan external subtitles for {}: {}", asset.filePath(), ex.getMessage());
		}

		return found;
	}

	private boolean matchesVideoBase(String videoBaseName, String subtitleBaseName) {
		String lowerVideo = videoBaseName.toLowerCase(Locale.ROOT);
		String lowerSub = subtitleBaseName.toLowerCase(Locale.ROOT);
		if (lowerSub.equals(lowerVideo)) {
			return true;
		}
		if (!lowerSub.startsWith(lowerVideo) || lowerSub.length() <= lowerVideo.length()) {
			return false;
		}
		char separator = lowerSub.charAt(lowerVideo.length());
		return separator == '.' || separator == '-' || separator == '_' || separator == ' ';
	}

	private String extractExternalLanguage(String videoBaseName, String subtitleBaseName) {
		if (subtitleBaseName.length() <= videoBaseName.length() + 1) {
			return null;
		}
		String suffix = subtitleBaseName.substring(videoBaseName.length() + 1).trim();
		return suffix.isEmpty() ? null : suffix;
	}

	private String readSubtitleText(Path filePath) throws IOException {
		byte[] bytes = Files.readAllBytes(filePath);
		try {
			return StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes))
					.toString();
		}
		catch (CharacterCodingException ex) {
			return new String(bytes, WINDOWS_1252);
		}
	}

	private String buildExternalLabel(String language, String ext) {
		String format = ext.toUpperCase(Locale.ROOT);
		if (language != null) {
			return language.toUpperCase(Locale.ROOT) + " (" + format + ")";
		}
		return "Externa (" + format + ")";
	}

	private Path resolveSubtitleCachePath(
			String mediaId,
			String trackId,
			long versionStamp,
			String variantSuffix
	) {
		Path cacheRoot = ffmpegProperties.cacheDirPath().toAbsolutePath().normalize();
		String safeMediaId = sanitizeToken(mediaId);
		String safeTrackId = sanitizeToken(trackId);
		return cacheRoot.resolve("subtitles")
				.resolve(safeMediaId)
				.resolve(safeTrackId + "-" + versionStamp + variantSuffix + ".vtt");
	}

	private void writeCacheAtomically(Path target, String content) throws IOException {
		Path parentDir = target.getParent();
		Files.createDirectories(parentDir);
		Path tempFile = Files.createTempFile(parentDir, "sub-", ".vtt.tmp");
		try {
			Files.writeString(tempFile, content, StandardCharsets.UTF_8);
			Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException ex) {
			deleteQuietly(tempFile);
			throw ex;
		}
	}

	private long resolveLastModifiedMillis(Path path) {
		try {
			return Files.getLastModifiedTime(path).toMillis();
		}
		catch (IOException ex) {
			return 0L;
		}
	}

	private List<Path> resolveConfiguredRoots() {
		List<Path> roots = new ArrayList<>();
		for (Path configuredRoot : mediaProperties.libraryDirPaths()) {
			pathSecurityValidator.resolveRealRoot(configuredRoot).ifPresent(roots::add);
		}
		return roots;
	}

	private String generateExternalId(String relativePath) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(("ext:" + relativePath).getBytes(StandardCharsets.UTF_8));
			return "ext-" + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, 12));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 algorithm not available", ex);
		}
	}

	private String stripExtension(String fileName) {
		int dot = fileName.lastIndexOf('.');
		return dot > 0 ? fileName.substring(0, dot) : fileName;
	}

	private String extractExtension(String fileName) {
		int dot = fileName.lastIndexOf('.');
		if (dot < 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private String sanitizeToken(String value) {
		return value.replaceAll("[^A-Za-z0-9_-]", "_");
	}

	private void deleteQuietly(Path path) {
		if (path != null) {
			try {
				Files.deleteIfExists(path);
			}
			catch (IOException ignored) {
				// Best-effort temp file cleanup
			}
		}
	}

	private record ExternalSubtitle(SubtitleTrack track, Path filePath) {
	}
}
