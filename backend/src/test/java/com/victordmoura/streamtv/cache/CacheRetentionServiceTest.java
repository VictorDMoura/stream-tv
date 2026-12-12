package com.victordmoura.streamtv.cache;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import com.victordmoura.streamtv.config.CacheProperties;
import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.hls.HlsSessionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CacheRetentionServiceTest {

	@Test
	void deletesExpiredHlsAndSubtitlesWhileProtectingActiveSessions(@TempDir Path cacheDir) throws Exception {
		Instant now = Instant.parse("2026-12-12T12:00:00Z");
		Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

		Path expiredSession = Files.createDirectories(cacheDir.resolve("hls/media-old/a0-100"));
		Path expiredSeg = Files.write(expiredSession.resolve("seg_00000.ts"), new byte[1024]);
		setModified(expiredSeg, now.minusSeconds(100 * 3600L));
		setModified(expiredSession, now.minusSeconds(100 * 3600L));

		Path activeExpiredSession = Files.createDirectories(cacheDir.resolve("hls/media-live/a0-200"));
		Path activeSeg = Files.write(activeExpiredSession.resolve("seg_00000.ts"), new byte[2048]);
		setModified(activeSeg, now.minusSeconds(120 * 3600L));
		setModified(activeExpiredSession, now.minusSeconds(120 * 3600L));

		Path freshSession = Files.createDirectories(cacheDir.resolve("hls/media-new/a0-300"));
		Path freshSeg = Files.write(freshSession.resolve("seg_00000.ts"), new byte[512]);
		setModified(freshSeg, now.minusSeconds(2 * 3600L));
		setModified(freshSession, now.minusSeconds(2 * 3600L));

		Path subDir = Files.createDirectories(cacheDir.resolve("subtitles"));
		Path expiredSub = Files.write(subDir.resolve("old.vtt"), new byte[256]);
		setModified(expiredSub, now.minusSeconds(400 * 3600L));
		Path freshSub = Files.write(subDir.resolve("fresh.vtt"), new byte[128]);
		setModified(freshSub, now.minusSeconds(10 * 3600L));

		HlsSessionService hlsSessionService = mock(HlsSessionService.class);
		when(hlsSessionService.activeSessionDirectories())
				.thenReturn(Set.of(activeExpiredSession.toAbsolutePath().normalize()));

		CacheRetentionService service = new CacheRetentionService(
				new CacheProperties(true, 1024L, 72L, 336L),
				new FfmpegProperties("ffmpeg", "ffprobe", cacheDir.toString(), 15, 60, 4, 20, 30),
				hlsSessionService,
				fixedClock
		);

		CacheRetentionService.CacheCleanupReport report = service.runCleanup();

		assertThat(report.deletedEntries()).isEqualTo(2);
		assertThat(report.reclaimedBytes()).isEqualTo(1024L + 256L);
		assertThat(Files.exists(expiredSession)).isFalse();
		assertThat(Files.exists(cacheDir.resolve("hls/media-old"))).isFalse();
		assertThat(Files.exists(expiredSub)).isFalse();
		assertThat(Files.exists(activeExpiredSession)).isTrue();
		assertThat(Files.exists(freshSession)).isTrue();
		assertThat(Files.exists(freshSub)).isTrue();
	}

	@Test
	void evictsOldestSessionsByLruWhenExceedingMaxSizeBudget(@TempDir Path cacheDir) throws Exception {
		Instant now = Instant.parse("2026-12-12T12:00:00Z");
		Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

		Path oldest = Files.createDirectories(cacheDir.resolve("hls/m1/a0-1"));
		Path oldestFile = Files.write(oldest.resolve("seg_00000.ts"), new byte[4000]);
		setModified(oldestFile, now.minusSeconds(3600L));
		setModified(oldest, now.minusSeconds(3600L));

		Path middle = Files.createDirectories(cacheDir.resolve("hls/m2/a0-2"));
		Path middleFile = Files.write(middle.resolve("seg_00000.ts"), new byte[4000]);
		setModified(middleFile, now.minusSeconds(1800L));
		setModified(middle, now.minusSeconds(1800L));

		Path newest = Files.createDirectories(cacheDir.resolve("hls/m3/a0-3"));
		Path newestFile = Files.write(newest.resolve("seg_00000.ts"), new byte[4000]);
		setModified(newestFile, now.minusSeconds(60L));
		setModified(newest, now.minusSeconds(60L));

		HlsSessionService hlsSessionService = mock(HlsSessionService.class);
		when(hlsSessionService.activeSessionDirectories()).thenReturn(Set.of());

		CacheRetentionService service = new CacheRetentionService(
				new CacheProperties(true, 1024L, 72L, 336L),
				new FfmpegProperties("ffmpeg", "ffprobe", cacheDir.toString(), 15, 60, 4, 20, 30),
				hlsSessionService,
				fixedClock
		);

		CacheRetentionService.CacheCleanupReport report = service.runCleanup(5000L);

		assertThat(report.deletedEntries()).isEqualTo(2);
		assertThat(report.reclaimedBytes()).isEqualTo(8000L);
		assertThat(report.remainingBytes()).isEqualTo(4000L);
		assertThat(Files.exists(oldest)).isFalse();
		assertThat(Files.exists(middle)).isFalse();
		assertThat(Files.exists(newest)).isTrue();
	}

	private static void setModified(Path path, Instant instant) throws Exception {
		Files.setLastModifiedTime(path, FileTime.from(instant));
	}
}
