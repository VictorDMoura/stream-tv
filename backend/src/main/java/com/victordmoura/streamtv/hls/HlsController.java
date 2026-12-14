package com.victordmoura.streamtv.hls;

import java.util.concurrent.TimeUnit;

import com.victordmoura.streamtv.media.MediaAsset;
import com.victordmoura.streamtv.media.MediaCatalogService;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import com.victordmoura.streamtv.media.MediaProbeService;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/media/{id}/hls")
public class HlsController {

	private static final MediaType HLS_PLAYLIST_TYPE = MediaType.parseMediaType("application/vnd.apple.mpegurl");
	private static final MediaType MPEG_TS_TYPE = MediaType.parseMediaType("video/mp2t");

	private final MediaCatalogService catalogService;
	private final MediaProbeService probeService;
	private final HlsSessionService hlsSessionService;

	public HlsController(
			MediaCatalogService catalogService,
			MediaProbeService probeService,
			HlsSessionService hlsSessionService
	) {
		this.catalogService = catalogService;
		this.probeService = probeService;
		this.hlsSessionService = hlsSessionService;
	}

	@GetMapping("/{audioIndex}/index.m3u8")
	public ResponseEntity<Resource> getPlaylist(
			@PathVariable String id,
			@PathVariable int audioIndex,
			@RequestParam(name = "startSeconds", defaultValue = "0") double startSeconds
	) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaProbeInfo probeInfo = probeService.probe(asset);
		Resource playlist = hlsSessionService.resolvePlaylist(asset, probeInfo, audioIndex, startSeconds);
		return ResponseEntity.ok()
				.cacheControl(CacheControl.noCache())
				.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
				.contentType(HLS_PLAYLIST_TYPE)
				.body(playlist);
	}

	@GetMapping("/{audioIndex}/{segmentName}")
	public ResponseEntity<Resource> getSegment(
			@PathVariable String id,
			@PathVariable int audioIndex,
			@PathVariable String segmentName
	) {
		MediaAsset asset = catalogService.resolveAsset(id);
		MediaProbeInfo probeInfo = probeService.probe(asset);
		Resource segment = hlsSessionService.resolveSegment(asset, probeInfo, audioIndex, segmentName);
		return ResponseEntity.ok()
				.cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS))
				.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
				.contentType(MPEG_TS_TYPE)
				.body(segment);
	}
}
