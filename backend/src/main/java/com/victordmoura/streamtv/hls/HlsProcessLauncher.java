package com.victordmoura.streamtv.hls;

import java.io.IOException;
import java.util.List;

public interface HlsProcessLauncher {

	HlsProcessHandle start(List<String> command) throws IOException;

	interface HlsProcessHandle {

		boolean isAlive();

		int exitCodeOrMinusOne();

		void stop();
	}
}
