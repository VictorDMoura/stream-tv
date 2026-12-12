package com.victordmoura.streamtv.monitoring;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.victordmoura.streamtv.media.MediaCatalogService;
import com.victordmoura.streamtv.monitoring.StreamTelemetryService.RequestKind;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class StreamTelemetryFilter extends OncePerRequestFilter {

	private static final Pattern HLS_PLAYLIST_PATTERN = Pattern.compile(
			"^/api/media/([^/]+)/hls/(\\d+)/index\\.m3u8$"
	);
	private static final Pattern HLS_SEGMENT_PATTERN = Pattern.compile("^/api/media/([^/]+)/hls/(\\d+)/[^/]+$");
	private static final Pattern DIRECT_STREAM_PATTERN = Pattern.compile("^/api/media/([^/]+)/stream$");
	private static final Pattern SUBTITLE_PATTERN = Pattern.compile("^/api/media/([^/]+)/subtitles/[^/]+$");
	private static final Pattern DETAILS_PATTERN = Pattern.compile("^/api/media/([^/]+)$");

	private final StreamTelemetryService telemetryService;
	private final MediaCatalogService catalogService;

	public StreamTelemetryFilter(StreamTelemetryService telemetryService, MediaCatalogService catalogService) {
		this.telemetryService = telemetryService;
		this.catalogService = catalogService;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String uri = request.getRequestURI();
		return uri == null || !uri.startsWith("/api/media");
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain
	) throws ServletException, IOException {
		ParsedTarget target = parseTarget(request.getRequestURI());
		CountingResponseWrapper wrappedResponse = new CountingResponseWrapper(response);
		long startNanos = System.nanoTime();
		boolean disconnected = false;

		try {
			filterChain.doFilter(request, wrappedResponse);
		}
		catch (IOException | ServletException | RuntimeException ex) {
			if (isClientDisconnect(ex)) {
				disconnected = true;
			}
			throw ex;
		}
		finally {
			long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
			boolean streamAborted = disconnected || wrappedResponse.hadWriteFailure();
			String mediaTitle = target.mediaId() != null
					? catalogService.findCachedTitle(target.mediaId()).orElse(null)
					: null;

			telemetryService.record(new StreamTelemetryService.StreamRequestEvent(
					request.getRemoteAddr(),
					request.getHeader(HttpHeaders.USER_AGENT),
					target.kind(),
					target.mode(),
					target.mediaId(),
					mediaTitle,
					target.audioIndex(),
					wrappedResponse.getStatus(),
					wrappedResponse.bytesWritten(),
					latencyMs,
					streamAborted
			));
		}
	}

	private ParsedTarget parseTarget(String uri) {
		Matcher playlist = HLS_PLAYLIST_PATTERN.matcher(uri);
		if (playlist.matches()) {
			Integer audioIdx = parseIntOrNull(playlist.group(2));
			return new ParsedTarget(
					RequestKind.HLS_PLAYLIST, "HLS", playlist.group(1), audioIdx
			);
		}
		Matcher segment = HLS_SEGMENT_PATTERN.matcher(uri);
		if (segment.matches()) {
			Integer audioIdx = parseIntOrNull(segment.group(2));
			return new ParsedTarget(
					RequestKind.HLS_SEGMENT, "HLS", segment.group(1), audioIdx
			);
		}
		Matcher stream = DIRECT_STREAM_PATTERN.matcher(uri);
		if (stream.matches()) {
			return new ParsedTarget(RequestKind.DIRECT_STREAM, "DIRECT", stream.group(1), null);
		}
		Matcher subtitle = SUBTITLE_PATTERN.matcher(uri);
		if (subtitle.matches()) {
			return new ParsedTarget(RequestKind.SUBTITLE, "SUBTITLE", subtitle.group(1), null);
		}
		Matcher details = DETAILS_PATTERN.matcher(uri);
		if (details.matches()) {
			return new ParsedTarget(RequestKind.DETAILS, "DETAILS", details.group(1), null);
		}
		return new ParsedTarget(RequestKind.CATALOG, "CATALOG", null, null);
	}

	private Integer parseIntOrNull(String value) {
		try {
			return Integer.parseInt(value);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private boolean isClientDisconnect(Throwable ex) {
		Throwable current = ex;
		while (current != null) {
			String name = current.getClass().getSimpleName();
			if (name.contains("ClientAbort") || name.contains("AsyncRequestNotUsable")) {
				return true;
			}
			String msg = current.getMessage();
			if (current instanceof IOException && msg != null) {
				String lower = msg.toLowerCase();
				if (lower.contains("broken pipe")
						|| lower.contains("connection reset")
						|| lower.contains("an established connection was aborted")
						|| lower.contains("foi anulada")) {
					return true;
				}
			}
			current = current.getCause();
		}
		return false;
	}

	private record ParsedTarget(RequestKind kind, String mode, String mediaId, Integer audioIndex) {
	}

	private static final class CountingResponseWrapper extends HttpServletResponseWrapper {

		private long bytesWritten;
		private boolean writeFailure;
		private ServletOutputStream countingStream;
		private PrintWriter countingWriter;

		private CountingResponseWrapper(HttpServletResponse response) {
			super(response);
		}

		@Override
		public ServletOutputStream getOutputStream() throws IOException {
			if (countingStream == null) {
				ServletOutputStream delegate = super.getOutputStream();
				countingStream = new ServletOutputStream() {
					@Override
					public boolean isReady() {
						return delegate.isReady();
					}

					@Override
					public void setWriteListener(WriteListener listener) {
						delegate.setWriteListener(listener);
					}

					@Override
					public void write(int b) throws IOException {
						try {
							delegate.write(b);
							bytesWritten++;
						}
						catch (IOException ex) {
							writeFailure = true;
							throw ex;
						}
					}

					@Override
					public void write(byte[] b, int off, int len) throws IOException {
						try {
							delegate.write(b, off, len);
							bytesWritten += len;
						}
						catch (IOException ex) {
							writeFailure = true;
							throw ex;
						}
					}

					@Override
					public void flush() throws IOException {
						try {
							delegate.flush();
						}
						catch (IOException ex) {
							writeFailure = true;
							throw ex;
						}
					}
				};
			}
			return countingStream;
		}

		@Override
		public PrintWriter getWriter() throws IOException {
			if (countingWriter == null) {
				String encoding = getCharacterEncoding();
				String charset = encoding != null ? encoding : StandardCharsets.UTF_8.name();
				countingWriter = new PrintWriter(
						new OutputStreamWriter(getOutputStream(), charset),
						true
				);
			}
			return countingWriter;
		}

		@Override
		public void flushBuffer() throws IOException {
			if (countingWriter != null) {
				countingWriter.flush();
			}
			super.flushBuffer();
		}

		private long bytesWritten() {
			return bytesWritten;
		}

		private boolean hadWriteFailure() {
			return writeFailure;
		}
	}
}
