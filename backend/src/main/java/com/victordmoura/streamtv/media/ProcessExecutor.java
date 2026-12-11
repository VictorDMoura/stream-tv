package com.victordmoura.streamtv.media;

import java.time.Duration;
import java.util.List;

public interface ProcessExecutor {

	ProcessResult execute(List<String> command, Duration timeout);

	record ProcessResult(int exitCode, String stdout, String stderr, boolean timedOut, boolean executableMissing) {

		public boolean isSuccess() {
			return !timedOut && !executableMissing && exitCode == 0;
		}
	}
}
