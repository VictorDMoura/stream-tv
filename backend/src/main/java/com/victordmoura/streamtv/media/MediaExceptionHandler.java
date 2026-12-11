package com.victordmoura.streamtv.media;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class MediaExceptionHandler {

	@ExceptionHandler(MediaNotFoundException.class)
	public ProblemDetail handleNotFound(MediaNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
		problem.setTitle("Media Not Found");
		return problem;
	}

	@ExceptionHandler(InvalidRangeException.class)
	public ResponseEntity<ProblemDetail> handleInvalidRange(InvalidRangeException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
				HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE,
				ex.getMessage()
		);
		problem.setTitle("Range Not Satisfiable");
		return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
				.header(HttpHeaders.CONTENT_RANGE, "bytes */" + ex.getContentLength())
				.body(problem);
	}
}
