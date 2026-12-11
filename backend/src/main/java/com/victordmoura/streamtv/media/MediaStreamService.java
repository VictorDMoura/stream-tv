package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import com.victordmoura.streamtv.config.MediaProperties;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpRange;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Service;

@Service
public class MediaStreamService {

	private final MediaProperties properties;

	public MediaStreamService(MediaProperties properties) {
		this.properties = properties;
	}

	public sealed interface StreamPayload permits FullStream, PartialStream {
		Resource resource();
		MediaType mediaType();
		long contentLength();
	}

	public record FullStream(Resource resource, MediaType mediaType, long contentLength) implements StreamPayload {
	}

	public record PartialStream(
			Resource resource,
			MediaType mediaType,
			long start,
			long end,
			long totalLength
	) implements StreamPayload {
		@Override
		public long contentLength() {
			return end - start + 1;
		}

		public String contentRangeHeader() {
			return "bytes " + start + "-" + end + "/" + totalLength;
		}
	}

	public StreamPayload prepareStream(MediaAsset asset, String rangeHeader) {
		long totalLength = resolveContentLength(asset);
		Resource fullResource = new FileSystemResource(asset.filePath());
		MediaType mediaType = resolveMediaType(asset, fullResource);

		if (rangeHeader == null || rangeHeader.isBlank()) {
			return new FullStream(fullResource, mediaType, totalLength);
		}

		if (totalLength == 0) {
			throw new InvalidRangeException(0, "Cannot serve byte range for an empty media file");
		}

		List<HttpRange> ranges;
		try {
			ranges = HttpRange.parseRanges(rangeHeader);
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidRangeException(totalLength, "Malformed Range header");
		}

		if (ranges.isEmpty()) {
			return new FullStream(fullResource, mediaType, totalLength);
		}

		HttpRange range = ranges.getFirst();
		long start = range.getRangeStart(totalLength);
		long requestedEnd = range.getRangeEnd(totalLength);

		if (start < 0 || start >= totalLength || requestedEnd < start) {
			throw new InvalidRangeException(totalLength, "Requested byte range is outside file bounds");
		}

		long requestedLength = requestedEnd - start + 1;
		long boundedLength = Math.min(properties.chunkSizeBytes(), requestedLength);
		long boundedEnd = start + boundedLength - 1;
		Resource boundedResource = new BoundedFileResource(asset.filePath(), start, boundedLength);

		return new PartialStream(boundedResource, mediaType, start, boundedEnd, totalLength);
	}

	private long resolveContentLength(MediaAsset asset) {
		try {
			return Files.size(asset.filePath());
		}
		catch (IOException ex) {
			throw new MediaNotFoundException(asset.item().id());
		}
	}

	private MediaType resolveMediaType(MediaAsset asset, Resource resource) {
		String configuredType = asset.item().contentType();
		if (configuredType != null && !configuredType.isBlank()) {
			return MediaType.parseMediaType(configuredType);
		}
		return MediaTypeFactory.getMediaType(resource)
				.orElse(MediaType.APPLICATION_OCTET_STREAM);
	}
}
