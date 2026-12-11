package com.victordmoura.streamtv.media;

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
