package com.victordmoura.streamtv.media;

import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/media")
public class MediaController {

	private final MediaCatalogService catalogService;
	private final MediaStreamService streamService;

	public MediaController(MediaCatalogService catalogService, MediaStreamService streamService) {
		this.catalogService = catalogService;
		this.streamService = streamService;
	}

	@GetMapping
	public List<MediaItem> listMedia() {
		return catalogService.listMedia();
	}

	@GetMapping("/{id}")
	public MediaItem getMedia(@PathVariable String id) {
		return catalogService.getMedia(id);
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
					.contentType(full.mediaType())
					.contentLength(full.contentLength())
					.body(full.resource());
			case MediaStreamService.PartialStream partial -> ResponseEntity
					.status(HttpStatus.PARTIAL_CONTENT)
					.header(HttpHeaders.ACCEPT_RANGES, "bytes")
					.header(HttpHeaders.CONTENT_RANGE, partial.contentRangeHeader())
					.contentType(partial.mediaType())
					.contentLength(partial.contentLength())
					.body(partial.resource());
		};
	}
}
