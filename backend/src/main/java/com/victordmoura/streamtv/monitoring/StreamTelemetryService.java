package com.victordmoura.streamtv.monitoring;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import com.victordmoura.streamtv.config.MonitoringProperties;
import com.victordmoura.streamtv.hls.HlsSessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class StreamTelemetryService {

	private static final int THROUGHPUT_WINDOW_SECONDS = 5;
	private static final long PLAYBACK_STICKY_SECONDS = 12L;

	private final MonitoringProperties properties;
	private final HlsSessionService hlsSessionService;
	private final Clock clock;

	private final LongAdder totalRequests = new LongAdder();
	private final LongAdder streamRequests = new LongAdder();
	private final LongAdder hlsPlaylistRequests = new LongAdder();
	private final LongAdder hlsSegmentRequests = new LongAdder();
	private final LongAdder subtitleRequests = new LongAdder();
	private final LongAdder totalBytesSent = new LongAdder();
	private final LongAdder clientDisconnects = new LongAdder();
	private final LongAdder http4xxCount = new LongAdder();
	private final LongAdder http5xxCount = new LongAdder();
	private final LongAdder latencySumMs = new LongAdder();
	private final LongAdder latencySampleCount = new LongAdder();

	private final RollingThroughput globalThroughput = new RollingThroughput(THROUGHPUT_WINDOW_SECONDS);
	private final Map<ClientKey, ClientSessionState> clients = new ConcurrentHashMap<>();
	private final Deque<DashboardSnapshot.TelemetryEvent> recentEvents = new ConcurrentLinkedDeque<>();

	@Autowired
	public StreamTelemetryService(MonitoringProperties properties, HlsSessionService hlsSessionService) {
		this(properties, hlsSessionService, Clock.systemUTC());
	}

	StreamTelemetryService(MonitoringProperties properties, HlsSessionService hlsSessionService, Clock clock) {
		this.properties = properties;
		this.hlsSessionService = hlsSessionService;
		this.clock = clock;
	}

	public void record(StreamRequestEvent event) {
		Instant now = clock.instant();
		long nowSec = now.getEpochSecond();

		totalRequests.increment();
		switch (event.kind()) {
			case DIRECT_STREAM -> streamRequests.increment();
			case HLS_PLAYLIST -> hlsPlaylistRequests.increment();
			case HLS_SEGMENT -> hlsSegmentRequests.increment();
			case SUBTITLE -> subtitleRequests.increment();
			case DETAILS, CATALOG -> {
				// Counted under totalRequests only
			}
		}

		long bytes = Math.max(0L, event.bytesSent());
		if (bytes > 0L) {
			totalBytesSent.add(bytes);
			globalThroughput.add(nowSec, bytes);
		}

		boolean supersededSeek = isSupersededHlsSeek(event);

		if ((event.kind() == RequestKind.HLS_SEGMENT || event.kind() == RequestKind.DIRECT_STREAM)
				&& !supersededSeek) {
			latencySumMs.add(Math.max(0L, event.latencyMs()));
			latencySampleCount.increment();
		}

		if (event.clientDisconnected()) {
			clientDisconnects.increment();
		}
		if (event.statusCode() >= 500) {
			http5xxCount.increment();
		}
		else if (event.statusCode() >= 400 && !supersededSeek) {
			http4xxCount.increment();
		}

		String clientIp = normalizeIp(event.clientIp());
		String deviceLabel = detectDeviceLabel(event.userAgent());
		ClientKey key = new ClientKey(clientIp, deviceLabel);
		ClientSessionState state = clients.computeIfAbsent(key, ignored -> new ClientSessionState(now));

		PlaybackChange change = state.update(event, now, bytes);
		recordNotableEvents(now, clientIp, deviceLabel, event, change);
		pruneStaleClients(now);
	}

	public DashboardSnapshot snapshot() {
		Instant now = clock.instant();
		long nowSec = now.getEpochSecond();
		pruneStaleClients(now);

		long ttlSeconds = properties.activeSessionTtlSeconds();
		List<DashboardSnapshot.ActiveClientSnapshot> activeClients = new ArrayList<>();
		for (Map.Entry<ClientKey, ClientSessionState> entry : clients.entrySet()) {
			ClientSessionState state = entry.getValue();
			long idleSeconds = Math.max(0L, Duration.between(state.lastActivity(), now).getSeconds());
			if (idleSeconds <= ttlSeconds) {
				activeClients.add(state.toSnapshot(entry.getKey(), nowSec, idleSeconds));
			}
		}
		activeClients.sort(Comparator.comparingLong(DashboardSnapshot.ActiveClientSnapshot::idleSeconds));

		List<DashboardSnapshot.ActiveHlsSessionSnapshot> activeTranscodes = hlsSessionService
				.listActiveSessions()
				.stream()
				.map(session -> new DashboardSnapshot.ActiveHlsSessionSnapshot(
						session.mediaId(),
						session.mediaTitle(),
						session.audioIndex(),
						session.running(),
						session.pid(),
						session.lastAccessed()
				))
				.toList();

		double avgLatencyMs = latencySampleCount.sum() > 0L
				? roundOneDecimal((double) latencySumMs.sum() / latencySampleCount.sum())
				: 0.0;

		DashboardSnapshot.NetworkMetrics network = new DashboardSnapshot.NetworkMetrics(
				totalRequests.sum(),
				streamRequests.sum(),
				hlsPlaylistRequests.sum(),
				hlsSegmentRequests.sum(),
				subtitleRequests.sum(),
				totalBytesSent.sum(),
				globalThroughput.bytesPerSecond(nowSec),
				clientDisconnects.sum(),
				http4xxCount.sum(),
				http5xxCount.sum(),
				avgLatencyMs
		);

		return new DashboardSnapshot(
				now,
				collectServerMetrics(),
				network,
				activeClients,
				activeTranscodes,
				List.copyOf(recentEvents)
		);
	}

	private void recordNotableEvents(
			Instant now,
			String clientIp,
			String deviceLabel,
			StreamRequestEvent event,
			PlaybackChange change
	) {
		String targetTitle = event.mediaTitle() != null && !event.mediaTitle().isBlank()
				? event.mediaTitle()
				: (event.mediaId() != null ? event.mediaId() : "catalogo");

		if (change == PlaybackChange.STARTED_OR_SWITCHED_MEDIA) {
			String modeDesc = formatMode(event.mode(), event.audioIndex());
			String msg = deviceLabel + " iniciou '" + targetTitle + "' (" + modeDesc + ")";
			addEvent(now, "INFO", clientIp, msg);
		}
		else if (change == PlaybackChange.SWITCHED_AUDIO) {
			String modeDesc = formatMode(event.mode(), event.audioIndex());
			String msg = deviceLabel + " trocou audio em '" + targetTitle + "' (" + modeDesc + ")";
			addEvent(now, "INFO", clientIp, msg);
		}

		if (event.clientDisconnected()) {
			addEvent(
					now,
					"WARN",
					clientIp,
					"Conexao interrompida/queda em '" + targetTitle + "' (" + event.mode() + ")"
			);
		}
		else if (event.statusCode() >= 500) {
			addEvent(now, "ERROR", clientIp, "HTTP " + event.statusCode() + " em '" + targetTitle + "'");
		}
		else if (event.statusCode() >= 400
				&& event.kind() != RequestKind.CATALOG
				&& !isSupersededHlsSeek(event)) {
			addEvent(now, "WARN", clientIp, "HTTP " + event.statusCode() + " em '" + targetTitle + "'");
		}
	}

	private static boolean isSupersededHlsSeek(StreamRequestEvent event) {
		return event.statusCode() == 409 && event.kind() == RequestKind.HLS_SEGMENT;
	}

	private void addEvent(Instant timestamp, String level, String clientIp, String message) {
		recentEvents.addFirst(new DashboardSnapshot.TelemetryEvent(timestamp, level, clientIp, message));
		int limit = properties.recentEventsLimit();
		while (recentEvents.size() > limit) {
			recentEvents.pollLast();
		}
	}

	private void pruneStaleClients(Instant now) {
		long retentionSeconds = Math.max(properties.activeSessionTtlSeconds() * 5L, 300L);
		Instant cutoff = now.minusSeconds(retentionSeconds);
		clients.entrySet().removeIf(entry -> entry.getValue().lastActivity().isBefore(cutoff));
	}

	private DashboardSnapshot.ServerMetrics collectServerMetrics() {
		RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();
		MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
		ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
		OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();

		MemoryUsage heap = memoryBean.getHeapMemoryUsage();
		MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();

		double processCpu = -1.0;
		double systemCpu = -1.0;
		long systemTotalMem = -1L;
		long systemFreeMem = -1L;

		if (osBean instanceof com.sun.management.OperatingSystemMXBean sunOs) {
			double procLoad = sunOs.getProcessCpuLoad();
			if (procLoad >= 0.0) {
				processCpu = roundOneDecimal(procLoad * 100.0);
			}
			double sysLoad = sunOs.getCpuLoad();
			if (sysLoad >= 0.0) {
				systemCpu = roundOneDecimal(sysLoad * 100.0);
			}
			systemTotalMem = sunOs.getTotalMemorySize();
			systemFreeMem = sunOs.getFreeMemorySize();
		}

		return new DashboardSnapshot.ServerMetrics(
				ProcessHandle.current().pid(),
				runtimeBean.getUptime() / 1000L,
				osBean.getAvailableProcessors(),
				processCpu,
				systemCpu,
				heap.getUsed(),
				heap.getMax(),
				nonHeap.getUsed(),
				systemTotalMem,
				systemFreeMem,
				threadBean.getThreadCount()
		);
	}

	static String detectDeviceLabel(String userAgent) {
		if (userAgent == null || userAgent.isBlank()) {
			return "Cliente LAN";
		}
		String ua = userAgent.toLowerCase(Locale.ROOT);
		if (ua.contains("web0s") || ua.contains("webos") || ua.contains("netcast") || ua.contains("smarttv")) {
			return "LG webOS TV";
		}
		if (ua.contains("ipad")) {
			return "iPad";
		}
		if (ua.contains("iphone")) {
			return "iPhone";
		}
		if (ua.contains("android")) {
			return ua.contains("mobile") ? "Android Phone" : "Android Tablet";
		}
		if (ua.contains("windows")) {
			return "Windows Browser";
		}
		if (ua.contains("macintosh") || ua.contains("mac os")) {
			return "macOS Browser";
		}
		if (ua.contains("linux")) {
			return "Linux Browser";
		}
		if (ua.contains("curl") || ua.contains("powershell") || ua.contains("wget")) {
			return "CLI / Script";
		}
		return "Navegador";
	}

	private static String normalizeIp(String ip) {
		if (ip == null || ip.isBlank()) {
			return "unknown";
		}
		if ("0:0:0:0:0:0:0:1".equals(ip)) {
			return "::1";
		}
		return ip.trim();
	}

	private static String formatMode(String mode, Integer audioIndex) {
		if ("HLS".equals(mode) && audioIndex != null) {
			return "HLS A#" + audioIndex;
		}
		return mode;
	}

	private static double roundOneDecimal(double value) {
		return Math.round(value * 10.0) / 10.0;
	}

	public enum RequestKind {
		CATALOG,
		DETAILS,
		DIRECT_STREAM,
		HLS_PLAYLIST,
		HLS_SEGMENT,
		SUBTITLE
	}

	public record StreamRequestEvent(
			String clientIp,
			String userAgent,
			RequestKind kind,
			String mode,
			String mediaId,
			String mediaTitle,
			Integer audioIndex,
			int statusCode,
			long bytesSent,
			long latencyMs,
			boolean clientDisconnected
	) {
	}

	private enum PlaybackChange {
		NONE,
		STARTED_OR_SWITCHED_MEDIA,
		SWITCHED_AUDIO
	}

	private record ClientKey(String clientIp, String deviceLabel) {
	}

	private static final class ClientSessionState {

		private volatile String mediaId;
		private volatile String mediaTitle;
		private volatile String mode = "CATALOG";
		private volatile Integer audioIndex;
		private volatile Instant lastActivity;
		private volatile Instant lastPlaybackActivity;
		private final LongAdder bytesTransferred = new LongAdder();
		private final LongAdder requestCount = new LongAdder();
		private final LongAdder disconnectCount = new LongAdder();
		private final RollingThroughput throughput = new RollingThroughput(THROUGHPUT_WINDOW_SECONDS);

		private ClientSessionState(Instant createdAt) {
			this.lastActivity = createdAt;
			this.lastPlaybackActivity = Instant.EPOCH;
		}

		private synchronized PlaybackChange update(StreamRequestEvent event, Instant now, long bytes) {
			requestCount.increment();
			if (bytes > 0L) {
				bytesTransferred.add(bytes);
				throughput.add(now.getEpochSecond(), bytes);
			}
			if (event.clientDisconnected()) {
				disconnectCount.increment();
			}
			lastActivity = now;

			boolean isPlayback = event.kind() == RequestKind.DIRECT_STREAM
					|| event.kind() == RequestKind.HLS_PLAYLIST
					|| event.kind() == RequestKind.HLS_SEGMENT;

			if (isPlayback) {
				PlaybackChange change = PlaybackChange.NONE;
				boolean sameMedia = Objects.equals(this.mediaId, event.mediaId());
				if (!sameMedia || !"HLS".equals(this.mode) && !"DIRECT".equals(this.mode)) {
					change = PlaybackChange.STARTED_OR_SWITCHED_MEDIA;
				}
				else if ("HLS".equals(event.mode())
						&& event.audioIndex() != null
						&& !Objects.equals(this.audioIndex, event.audioIndex())) {
					change = PlaybackChange.SWITCHED_AUDIO;
				}
				this.mediaId = event.mediaId();
				this.mediaTitle = event.mediaTitle();
				this.mode = event.mode();
				this.audioIndex = event.audioIndex();
				this.lastPlaybackActivity = now;
				return change;
			}

			boolean recentlyPlaying = Duration.between(lastPlaybackActivity, now).getSeconds()
					<= PLAYBACK_STICKY_SECONDS;
			if (!recentlyPlaying) {
				if (event.mediaId() != null) {
					this.mediaId = event.mediaId();
					this.mediaTitle = event.mediaTitle();
				}
				else {
					this.mediaId = null;
					this.mediaTitle = null;
				}
				this.mode = event.mode();
				this.audioIndex = null;
			}
			return PlaybackChange.NONE;
		}

		private Instant lastActivity() {
			return lastActivity;
		}

		private DashboardSnapshot.ActiveClientSnapshot toSnapshot(
				ClientKey key,
				long nowSec,
				long idleSeconds
		) {
			return new DashboardSnapshot.ActiveClientSnapshot(
					key.clientIp(),
					key.deviceLabel(),
					mediaId,
					mediaTitle,
					mode,
					audioIndex,
					bytesTransferred.sum(),
					throughput.bytesPerSecond(nowSec),
					requestCount.sum(),
					disconnectCount.sum(),
					lastActivity,
					idleSeconds
			);
		}
	}

	private static final class RollingThroughput {

		private final int windowSeconds;
		private final AtomicLong[] bucketEpochs;
		private final LongAdder[] bucketBytes;

		private RollingThroughput(int windowSeconds) {
			this.windowSeconds = windowSeconds;
			this.bucketEpochs = new AtomicLong[windowSeconds];
			this.bucketBytes = new LongAdder[windowSeconds];
			for (int i = 0; i < windowSeconds; i++) {
				this.bucketEpochs[i] = new AtomicLong(-1L);
				this.bucketBytes[i] = new LongAdder();
			}
		}

		private void add(long epochSecond, long bytes) {
			int slot = (int) Math.floorMod(epochSecond, windowSeconds);
			long current = bucketEpochs[slot].get();
			if (current != epochSecond) {
				if (bucketEpochs[slot].compareAndSet(current, epochSecond)) {
					bucketBytes[slot].reset();
				}
			}
			bucketBytes[slot].add(bytes);
		}

		private long bytesPerSecond(long nowEpochSecond) {
			long total = 0L;
			long minValid = nowEpochSecond - windowSeconds + 1L;
			for (int i = 0; i < windowSeconds; i++) {
				long epoch = bucketEpochs[i].get();
				if (epoch >= minValid && epoch <= nowEpochSecond) {
					total += bucketBytes[i].sum();
				}
			}
			return total / windowSeconds;
		}
	}
}
