package com.victordmoura.streamtv.hls;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class DefaultHlsProcessLauncher implements HlsProcessLauncher {

	private static final Logger log = LoggerFactory.getLogger(DefaultHlsProcessLauncher.class);

	@Override
	public HlsProcessHandle start(List<String> command) throws IOException {
		ProcessBuilder builder = new ProcessBuilder(command);
		builder.redirectErrorStream(true);
		Process process = builder.start();
		drainOutputInBackground(process.getInputStream());
		return new OsHlsProcessHandle(process);
	}

	private void drainOutputInBackground(InputStream inputStream) {
		Thread drainer = Thread.ofVirtual().name("ffmpeg-hls-drain").unstarted(() -> {
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(inputStream, StandardCharsets.UTF_8)
			)) {
				String line;
				while ((line = reader.readLine()) != null) {
					log.debug("ffmpeg-hls: {}", line);
				}
			}
			catch (IOException ignored) {
				// Process closed stream on shutdown
			}
		});
		drainer.start();
	}

	private static final class OsHlsProcessHandle implements HlsProcessHandle {

		private final Process process;

		private OsHlsProcessHandle(Process process) {
			this.process = process;
		}

		@Override
		public boolean isAlive() {
			return process.isAlive();
		}

		@Override
		public int exitCodeOrMinusOne() {
			return process.isAlive() ? -1 : process.exitValue();
		}

		@Override
		public long pidOrMinusOne() {
			return process.pid();
		}

		@Override
		public void stop() {
			if (!process.isAlive()) {
				return;
			}
			process.destroy();
			try {
				if (!process.waitFor(2, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					process.waitFor(2, TimeUnit.SECONDS);
				}
			}
			catch (InterruptedException ex) {
				process.destroyForcibly();
				Thread.currentThread().interrupt();
			}
		}
	}
}
