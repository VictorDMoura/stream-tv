package com.victordmoura.streamtv.media;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.victordmoura.streamtv.config.FfmpegProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class MediaProbeServiceTest {

	private static final String SAMPLE_FFPROBE_JSON = """
			{
			  "format": {
			    "duration": "7325.42"
			  },
			  "streams": [
			    {
			      "index": 0,
			      "codec_type": "video",
			      "codec_name": "hevc",
			      "width": 1920,
			      "height": 1080,
			      "pix_fmt": "yuv420p10le",
			      "disposition": { "default": 1, "attached_pic": 0 }
			    },
			    {
			      "index": 1,
			      "codec_type": "video",
			      "codec_name": "mjpeg",
			      "width": 600,
			      "height": 900,
			      "disposition": { "default": 0, "attached_pic": 1 }
			    },
			    {
			      "index": 2,
			      "codec_type": "audio",
			      "codec_name": "eac3",
			      "channels": 6,
			      "disposition": { "default": 1, "attached_pic": 0 },
			      "tags": { "language": "por", "title": "Dublado 5.1" }
			    },
			    {
			      "index": 3,
			      "codec_type": "audio",
			      "codec_name": "eac3",
			      "channels": 6,
			      "disposition": { "default": 0, "attached_pic": 0 },
			      "tags": { "language": "eng", "title": "Original" }
			    },
			    {
			      "index": 4,
			      "codec_type": "subtitle",
			      "codec_name": "subrip",
			      "disposition": { "default": 1, "attached_pic": 0 },
			      "tags": { "language": "por", "title": "Português" }
			    },
			    {
			      "index": 5,
			      "codec_type": "subtitle",
			      "codec_name": "hdmv_pgs_subtitle",
			      "disposition": { "default": 0, "attached_pic": 0 },
			      "tags": { "language": "eng" }
			    }
			  ]
			}
			""";

	@Test
	void parsesVideoDualAudioAndSubtitlesAndCachesResult() {
		AtomicInteger calls = new AtomicInteger();
		ProcessExecutor stubExecutor = (command, timeout) -> {
			calls.incrementAndGet();
			assertThat(command).startsWith("ffprobe", "-v", "quiet", "-print_format", "json");
			return new ProcessExecutor.ProcessResult(0, SAMPLE_FFPROBE_JSON, "", false, false);
		};

		FfmpegProperties props = new FfmpegProperties("ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30);
		MediaProbeService service = new MediaProbeService(props, stubExecutor, JsonMapper.builder().build());

		MediaAsset asset = sampleAsset();
		MediaProbeInfo info = service.probe(asset);
		MediaProbeInfo cached = service.probe(asset);

		assertThat(calls.get()).isEqualTo(1);
		assertThat(cached).isEqualTo(info);
		assertThat(info.durationSeconds()).isEqualTo(7325.42);
		assertThat(info.videoCodec()).isEqualTo("hevc");
		assertThat(info.width()).isEqualTo(1920);
		assertThat(info.height()).isEqualTo(1080);
		assertThat(info.pixelFormat()).isEqualTo("yuv420p10le");

		assertThat(info.audioTracks()).hasSize(2);
		assertThat(info.audioTracks().get(0).language()).isEqualTo("por");
		assertThat(info.audioTracks().get(0).defaultTrack()).isTrue();
		assertThat(info.audioTracks().get(1).audioIndex()).isEqualTo(1);
		assertThat(info.audioTracks().get(1).language()).isEqualTo("eng");

		assertThat(info.embeddedSubtitles()).hasSize(2);
		assertThat(info.embeddedSubtitles().get(0).id()).isEqualTo("emb-0");
		assertThat(info.embeddedSubtitles().get(0).textBased()).isTrue();
		assertThat(info.embeddedSubtitles().get(1).id()).isEqualTo("emb-1");
		assertThat(info.embeddedSubtitles().get(1).textBased()).isFalse();
	}

	@Test
	void degradesGracefullyWhenFfprobeIsMissingOrFails() {
		ProcessExecutor missingExecutor = (command, timeout) ->
				new ProcessExecutor.ProcessResult(-1, "", "not found", false, true);

		FfmpegProperties props = new FfmpegProperties("ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30);
		MediaProbeService service = new MediaProbeService(props, missingExecutor, JsonMapper.builder().build());

		MediaProbeInfo info = service.probe(sampleAsset());

		assertThat(info).isEqualTo(MediaProbeInfo.empty());
		assertThat(info.audioTracks()).isEqualTo(List.of());
		assertThat(info.embeddedSubtitles()).isEqualTo(List.of());
	}

	@Test
	void fallsBackToStreamDurationTagWhenFormatDurationIsAbsent() {
		String jsonWithoutFormatDuration = """
				{
				  "format": {},
				  "streams": [
				    {
				      "index": 0,
				      "codec_type": "video",
				      "codec_name": "hevc",
				      "width": 1920,
				      "height": 1040,
				      "pix_fmt": "yuv420p10le",
				      "tags": { "DURATION-eng": "02:18:21.335000000" }
				    }
				  ]
				}
				""";
		ProcessExecutor stubExecutor = (command, timeout) ->
				new ProcessExecutor.ProcessResult(0, jsonWithoutFormatDuration, "", false, false);
		FfmpegProperties props = new FfmpegProperties("ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30);
		MediaProbeService service = new MediaProbeService(props, stubExecutor, JsonMapper.builder().build());

		MediaProbeInfo info = service.probe(sampleAsset());

		assertThat(info.durationSeconds()).isCloseTo(8301.335, org.assertj.core.data.Offset.offset(0.01));
		assertThat(info.isHdr()).isFalse();
	}

	@Test
	void detectsHdr10AndDolbyVisionColorMetadata() {
		String hdrDolbyJson = """
				{
				  "format": { "duration": "5629.0" },
				  "streams": [
				    {
				      "index": 0,
				      "codec_type": "video",
				      "codec_name": "hevc",
				      "width": 3832,
				      "height": 1600,
				      "pix_fmt": "yuv420p10le",
				      "color_space": "bt2020nc",
				      "color_transfer": "smpte2084",
				      "color_primaries": "bt2020",
				      "side_data_list": [
				        { "side_data_type": "Mastering display metadata" },
				        { "side_data_type": "DOVI configuration record" }
				      ]
				    }
				  ]
				}
				""";
		ProcessExecutor stubExecutor = (command, timeout) ->
				new ProcessExecutor.ProcessResult(0, hdrDolbyJson, "", false, false);
		FfmpegProperties props = new FfmpegProperties("ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 30);
		MediaProbeService service = new MediaProbeService(props, stubExecutor, JsonMapper.builder().build());

		MediaProbeInfo info = service.probe(sampleAsset());

		assertThat(info.isHdr()).isTrue();
		assertThat(info.dolbyVision()).isTrue();
		assertThat(info.colorTransfer()).isEqualTo("smpte2084");
		assertThat(info.colorPrimaries()).isEqualTo("bt2020");
		assertThat(info.colorSpace()).isEqualTo("bt2020nc");
	}

	private MediaAsset sampleAsset() {
		MediaItem item = new MediaItem(
				"media-1",
				"Demo Movie",
				"Demo_Movie.mkv",
				"video/x-matroska",
				1024L,
				"mkv",
				Instant.parse("2026-12-11T10:00:00Z")
		);
		return new MediaAsset(item, Path.of("Demo_Movie.mkv"));
	}
}
