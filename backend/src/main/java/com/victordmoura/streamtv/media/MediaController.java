package com.victordmoura.streamtv.media;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/media")
public class MediaController {

	private static final MediaType TEXT_VTT_UTF8 = new MediaType("text", "vtt", StandardCharsets.UTF_8);

	private final MediaCatalogService catalogService;
	private final MediaStreamService streamService;
	private final MediaProbeService probeService;
	private final SubtitleService subtitleService;
	private final PreviewFrameService previewFrameService;

	public MediaController(
			MediaCatalogService catalogService,
			MediaStreamService streamService,
			MediaProbeService probeService,
			SubtitleService subtitleService,
			PreviewFrameService previewFrameService
	) {
		this.catalogService = catalogService;
		this.streamService = streamService;
		this.probeService = probeService;
		this.subtitleService = subtitleService;
		this.previewFrameService = previewFrameService;
	}

	@GetMapping
	public List<MediaItem> listMedia(@RequestParam(defaultValue = "false") boolean refresh) {
		return catalogService.listMedia(refresh);
	}

	@GetMapping("/{id}")
	public MediaDetails getMedia(@PathVariable String id) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaProbeInfo probeInfo = probeService.probe(asset);
		List<SubtitleTrack> subtitles = subtitleService.listSubtitles(asset, probeInfo);
		return MediaDetails.of(asset.item(), probeInfo, subtitles);
	}

	@GetMapping("/{id}/stream")
	public ResponseEntity<Resource> streamMedia(
			@PathVariable String id,
			@RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader
	) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaStreamService.StreamPayload payload = streamService.prepareStream(asset, rangeHeader);

		return switch (payload) {
			case MediaStreamService.FullStream full -> ResponseEntity.ok()
					.header(HttpHeaders.ACCEPT_RANGES, "bytes")
					.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
					.contentType(full.mediaType())
					.contentLength(full.contentLength())
					.body(full.resource());
			case MediaStreamService.PartialStream partial -> ResponseEntity
					.status(HttpStatus.PARTIAL_CONTENT)
					.header(HttpHeaders.ACCEPT_RANGES, "bytes")
					.header(HttpHeaders.CONTENT_RANGE, partial.contentRangeHeader())
					.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
					.contentType(partial.mediaType())
					.contentLength(partial.contentLength())
					.body(partial.resource());
		};
	}

	@GetMapping("/{id}/subtitles/{trackId}")
	public ResponseEntity<Resource> getSubtitle(
			@PathVariable String id,
			@PathVariable String trackId
	) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaProbeInfo probeInfo = probeService.probe(asset);
		Resource webVtt = subtitleService.resolveWebVtt(asset, probeInfo, trackId);
		return ResponseEntity.ok()
				.cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS))
				.contentType(TEXT_VTT_UTF8)
				.body(webVtt);
	}

	@GetMapping("/{id}/preview-frame")
	public ResponseEntity<Resource> getPreviewFrame(@PathVariable String id) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaProbeInfo probeInfo = probeService.probe(asset);
		Resource frame = previewFrameService.resolvePreviewFrame(asset, probeInfo);
		return ResponseEntity.ok()
				.cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
				.contentType(MediaType.IMAGE_JPEG)
				.body(frame);
	}
}
