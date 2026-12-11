package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

@Component
public class DefaultProcessExecutor implements ProcessExecutor {

	@Override
	public ProcessResult execute(List<String> command, Duration timeout) {
		ProcessBuilder builder = new ProcessBuilder(command);
		Process process;
		try {
			process = builder.start();
		}
		catch (IOException ex) {
			return new ProcessResult(-1, "", ex.getMessage(), false, true);
		}

		CompletableFuture<String> stdoutFuture = readStreamAsync(process.getInputStream());
		CompletableFuture<String> stderrFuture = readStreamAsync(process.getErrorStream());

		try {
			boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
			if (!finished) {
				process.destroyForcibly();
				process.waitFor(2, TimeUnit.SECONDS);
				return new ProcessResult(
						-1, safeJoin(stdoutFuture), safeJoin(stderrFuture), true, false
				);
			}
			int exitCode = process.exitValue();
			return new ProcessResult(
					exitCode, safeJoin(stdoutFuture), safeJoin(stderrFuture), false, false
			);
		}
		catch (InterruptedException ex) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			return new ProcessResult(-1, "", "Process execution interrupted", true, false);
		}
	}

	private CompletableFuture<String> readStreamAsync(InputStream stream) {
		return CompletableFuture.supplyAsync(() -> {
			try (InputStream in = stream) {
				return new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
			catch (IOException ex) {
				return "";
			}
		});
	}

	private String safeJoin(CompletableFuture<String> future) {
		try {
			return future.get(2, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return "";
		}
		catch (ExecutionException | java.util.concurrent.TimeoutException ex) {
			return "";
		}
	}
}
