package com.victordmoura.streamtv.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import com.victordmoura.streamtv.config.MonitoringProperties;
import com.victordmoura.streamtv.hls.HlsSessionService;
import com.victordmoura.streamtv.monitoring.StreamTelemetryService.RequestKind;
import com.victordmoura.streamtv.monitoring.StreamTelemetryService.StreamRequestEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StreamTelemetryServiceTest {

	@Test
	void tracksActiveClientsThroughputErrorsAndExpiresIdleSessions() {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-12T12:00:00Z"));
		HlsSessionService hlsSessionService = mock(HlsSessionService.class);
		when(hlsSessionService.listActiveSessions()).thenReturn(List.of(
				new HlsSessionService.ActiveHlsSession(
						"movie-1", "Resident Evil", 1, true, 4321L, clock.instant()
				)
		));

		MonitoringProperties props = new MonitoringProperties(true, 30, 10);
		StreamTelemetryService service = new StreamTelemetryService(props, hlsSessionService, clock);

		service.record(new StreamRequestEvent(
				"198.51.100.20",
				"Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36",
				RequestKind.HLS_SEGMENT,
				"HLS",
				"movie-1",
				"Resident Evil",
				0,
				200,
				500_000L,
				40L,
				false
		));

		// Catalog poll right after should not overwrite active HLS playback state
		clock.advanceSeconds(2);
		service.record(new StreamRequestEvent(
				"198.51.100.20",
				"Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36",
				RequestKind.DETAILS,
				"DETAILS",
				"movie-1",
				"Resident Evil",
				null,
				200,
				2_000L,
				5L,
				false
		));

		// Audio switch + client disconnect event
		clock.advanceSeconds(1);
		service.record(new StreamRequestEvent(
				"198.51.100.20",
				"Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36",
				RequestKind.HLS_SEGMENT,
				"HLS",
				"movie-1",
				"Resident Evil",
				1,
				200,
				250_000L,
				60L,
				true
		));

		// Another client triggers 404
		service.record(new StreamRequestEvent(
				"198.51.100.35",
				"Mozilla/5.0 (Linux; Android 14; SM-X710) AppleWebKit/537.36",
				RequestKind.DIRECT_STREAM,
				"DIRECT",
				"missing",
				null,
				null,
				404,
				0L,
				10L,
				false
		));

		DashboardSnapshot snapshot = service.snapshot();

		assertThat(snapshot.server().pid()).isGreaterThan(0L);
		assertThat(snapshot.network().totalRequests()).isEqualTo(4L);
		assertThat(snapshot.network().hlsSegmentRequests()).isEqualTo(2L);
		assertThat(snapshot.network().streamRequests()).isEqualTo(1L);
		assertThat(snapshot.network().totalBytesSent()).isEqualTo(752_000L);
		assertThat(snapshot.network().currentThroughputBytesPerSec()).isGreaterThan(0L);
		assertThat(snapshot.network().clientDisconnects()).isEqualTo(1L);
		assertThat(snapshot.network().http4xxCount()).isEqualTo(1L);
		assertThat(snapshot.network().avgSegmentLatencyMs()).isGreaterThan(0.0);

		assertThat(snapshot.activeClients()).hasSize(2);
		DashboardSnapshot.ActiveClientSnapshot tvClient = snapshot.activeClients().stream()
				.filter(c -> c.clientIp().equals("198.51.100.20"))
				.findFirst()
				.orElseThrow();
		assertThat(tvClient.deviceLabel()).isEqualTo("LG webOS TV");
		assertThat(tvClient.mediaTitle()).isEqualTo("Resident Evil");
		assertThat(tvClient.mode()).isEqualTo("HLS");
		assertThat(tvClient.audioIndex()).isEqualTo(1);
		assertThat(tvClient.disconnectCount()).isEqualTo(1L);

		assertThat(snapshot.activeTranscodes()).hasSize(1);
		assertThat(snapshot.activeTranscodes().getFirst().pid()).isEqualTo(4321L);
		assertThat(snapshot.recentEvents()).isNotEmpty();

		// Advance past 30s active TTL -> active clients become empty
		clock.advanceSeconds(35);
		assertThat(service.snapshot().activeClients()).isEmpty();
	}

	@Test
	void excludesSupersededHlsSeekConflictFromErrorCountersAndLatency() {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-14T17:16:00Z"));
		HlsSessionService hlsSessionService = mock(HlsSessionService.class);
		when(hlsSessionService.listActiveSessions()).thenReturn(List.of());

		StreamTelemetryService service = new StreamTelemetryService(
				new MonitoringProperties(true, 30, 10), hlsSessionService, clock
		);

		service.record(new StreamRequestEvent(
				"198.51.100.20",
				"Mozilla/5.0 (Web0S; Linux/SmartTV)",
				RequestKind.HLS_SEGMENT,
				"HLS",
				"movie-1",
				"Resident Evil",
				1,
				200,
				500_000L,
				100L,
				false
		));
		service.record(new StreamRequestEvent(
				"198.51.100.20",
				"Mozilla/5.0 (Web0S; Linux/SmartTV)",
				RequestKind.HLS_SEGMENT,
				"HLS",
				"movie-1",
				"Resident Evil",
				1,
				409,
				0L,
				5_000L,
				false
		));

		DashboardSnapshot snapshot = service.snapshot();
		assertThat(snapshot.network().http4xxCount()).isZero();
		assertThat(snapshot.network().http5xxCount()).isZero();
		assertThat(snapshot.network().avgSegmentLatencyMs()).isEqualTo(100.0);
		assertThat(snapshot.recentEvents())
				.noneMatch(ev -> "WARN".equals(ev.level()) || "ERROR".equals(ev.level()));
	}

	@Test
	void detectsFriendlyDeviceLabelsFromUserAgent() {
		assertThat(StreamTelemetryService.detectDeviceLabel("Mozilla/5.0 (Web0S; Linux/SmartTV)"))
				.isEqualTo("LG webOS TV");
		assertThat(StreamTelemetryService.detectDeviceLabel("Mozilla/5.0 (iPad; CPU OS 17_0)"))
				.isEqualTo("iPad");
		assertThat(StreamTelemetryService.detectDeviceLabel("Mozilla/5.0 (Linux; Android 14; Mobile)"))
				.isEqualTo("Android Phone");
		assertThat(StreamTelemetryService.detectDeviceLabel("Mozilla/5.0 (Linux; Android 14; Tab)"))
				.isEqualTo("Android Tablet");
		assertThat(StreamTelemetryService.detectDeviceLabel("Mozilla/5.0 (Windows NT 10.0; Win64)"))
				.isEqualTo("Windows Browser");
		assertThat(StreamTelemetryService.detectDeviceLabel(null))
				.isEqualTo("Cliente LAN");
	}

	private static final class MutableClock extends Clock {

		private Instant current;

		private MutableClock(Instant initial) {
			this.current = initial;
		}

		private void advanceSeconds(long seconds) {
			this.current = this.current.plusSeconds(seconds);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return current;
		}
	}
}
