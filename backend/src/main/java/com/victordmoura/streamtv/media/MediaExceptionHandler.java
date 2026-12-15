package com.victordmoura.streamtv.media;

import com.victordmoura.streamtv.hls.AudioTrackNotFoundException;
import com.victordmoura.streamtv.hls.HlsSeekSupersededException;
import com.victordmoura.streamtv.hls.HlsSegmentNotFoundException;
import com.victordmoura.streamtv.hls.HlsUnavailableException;
import com.victordmoura.streamtv.monitoring.MonitoringAccessDeniedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class MediaExceptionHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler(MediaNotFoundException.class)
	public ProblemDetail handleNotFound(MediaNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Media item not found");
		problem.setTitle("Media Not Found");
		problem.setProperty("code", "MEDIA_NOT_FOUND");
		return problem;
	}

	@ExceptionHandler(SubtitleNotFoundException.class)
	public ProblemDetail handleSubtitleNotFound(SubtitleNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.NOT_FOUND, "Subtitle track not found"
		);
		problem.setTitle("Subtitle Not Found");
		problem.setProperty("code", "SUBTITLE_NOT_FOUND");
		return problem;
	}

	@ExceptionHandler(SubtitleUnavailableException.class)
	public ProblemDetail handleSubtitleUnavailable(SubtitleUnavailableException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.UNPROCESSABLE_CONTENT,
				ex.getMessage()
		);
		problem.setTitle("Subtitle Unavailable");
		problem.setProperty("code", "SUBTITLE_UNAVAILABLE");
		return problem;
	}

	@ExceptionHandler(AudioTrackNotFoundException.class)
	public ProblemDetail handleAudioNotFound(AudioTrackNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.NOT_FOUND, "Audio track not found"
		);
		problem.setTitle("Audio Track Not Found");
		problem.setProperty("code", "AUDIO_TRACK_NOT_FOUND");
		return problem;
	}

	@ExceptionHandler(HlsSegmentNotFoundException.class)
	public ProblemDetail handleHlsSegmentNotFound(HlsSegmentNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.NOT_FOUND, "HLS segment not found"
		);
		problem.setTitle("HLS Segment Not Found");
		problem.setProperty("code", "HLS_SEGMENT_NOT_FOUND");
		return problem;
	}

	@ExceptionHandler(HlsSeekSupersededException.class)
	public ProblemDetail handleHlsSeekSuperseded(HlsSeekSupersededException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.CONFLICT, ex.getMessage()
		);
		problem.setTitle("HLS Seek Superseded");
		problem.setProperty("code", "HLS_SEEK_SUPERSEDED");
		return problem;
	}

	@ExceptionHandler(HlsUnavailableException.class)
	public ProblemDetail handleHlsUnavailable(HlsUnavailableException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage()
		);
		problem.setTitle("HLS Stream Unavailable");
		problem.setProperty("code", "HLS_UNAVAILABLE");
		return problem;
	}

	@ExceptionHandler(PreviewFrameUnavailableException.class)
	public ProblemDetail handlePreviewUnavailable(PreviewFrameUnavailableException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage()
		);
		problem.setTitle("Preview Frame Unavailable");
		problem.setProperty("code", "PREVIEW_UNAVAILABLE");
		return problem;
	}

	@ExceptionHandler(MonitoringAccessDeniedException.class)
	public ProblemDetail handleMonitoringAccessDenied(MonitoringAccessDeniedException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
		problem.setTitle("Monitoring Access Denied");
		problem.setProperty("code", "MONITORING_LOOPBACK_ONLY");
		return problem;
	}

	@ExceptionHandler(InvalidRangeException.class)
	public ResponseEntity<ProblemDetail> handleInvalidRange(InvalidRangeException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE,
				ex.getMessage()
		);
		problem.setTitle("Range Not Satisfiable");
		problem.setProperty("code", "INVALID_RANGE");
		return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
				.header(HttpHeaders.CONTENT_RANGE, "bytes */" + ex.getContentLength())
				.body(problem);
	}
}
