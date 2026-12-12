package com.victordmoura.streamtv.monitoring;

import java.time.Instant;
import java.util.List;

public record DashboardSnapshot(
		Instant timestamp,
		ServerMetrics server,
		NetworkMetrics network,
		List<ActiveClientSnapshot> activeClients,
		List<ActiveHlsSessionSnapshot> activeTranscodes,
		List<TelemetryEvent> recentEvents
) {

	public record ServerMetrics(
			long pid,
			long uptimeSeconds,
			int availableProcessors,
			double processCpuPercent,
			double systemCpuPercent,
			long heapUsedBytes,
			long heapMaxBytes,
			long nonHeapUsedBytes,
			long systemTotalMemoryBytes,
			long systemFreeMemoryBytes,
			int activeThreads
	) {
	}

	public record NetworkMetrics(
			long totalRequests,
			long streamRequests,
			long hlsPlaylistRequests,
			long hlsSegmentRequests,
			long subtitleRequests,
			long totalBytesSent,
			long currentThroughputBytesPerSec,
			long clientDisconnects,
			long http4xxCount,
			long http5xxCount,
			double avgSegmentLatencyMs
	) {
	}

	public record ActiveClientSnapshot(
			String clientIp,
			String deviceLabel,
			String mediaId,
			String mediaTitle,
			String mode,
			Integer audioIndex,
			long bytesTransferred,
			long throughputBytesPerSec,
			long requestCount,
			long disconnectCount,
			Instant lastActivity,
			long idleSeconds
	) {
	}

	public record ActiveHlsSessionSnapshot(
			String mediaId,
			String mediaTitle,
			int audioIndex,
			boolean running,
			long pid,
			Instant lastAccessed
	) {
	}

	public record TelemetryEvent(
			Instant timestamp,
			String level,
			String clientIp,
			String message
	) {
	}
}
