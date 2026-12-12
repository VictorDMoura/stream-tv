package com.victordmoura.streamtv.hls;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.TranscodeProperties;
import com.victordmoura.streamtv.media.ProcessExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class VideoEncoderDetector {

	private static final Logger log = LoggerFactory.getLogger(VideoEncoderDetector.class);
	private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);
	private static final Path VAAPI_RENDER_NODE = Path.of("/dev/dri/renderD128");

	private final FfmpegProperties ffmpegProperties;
	private final TranscodeProperties transcodeProperties;
	private final ProcessExecutor processExecutor;
	private final AtomicReference<VideoEncoder> cachedEncoder = new AtomicReference<>();

	public VideoEncoderDetector(
			FfmpegProperties ffmpegProperties,
			TranscodeProperties transcodeProperties,
			ProcessExecutor processExecutor
	) {
		this.ffmpegProperties = ffmpegProperties;
		this.transcodeProperties = transcodeProperties;
		this.processExecutor = processExecutor;
	}

	public VideoEncoder resolveEncoder() {
		VideoEncoder cached = cachedEncoder.get();
		if (cached != null) {
			return cached;
		}
		VideoEncoder detected = detectEncoder();
		cachedEncoder.compareAndSet(null, detected);
		return cachedEncoder.get();
	}

	private VideoEncoder detectEncoder() {
		String configured = transcodeProperties.videoEncoder();
		if ("cpu".equals(configured) || "libx264".equals(configured)) {
			log.info("Configured software video encoder: libx264");
			return VideoEncoder.LIBX264;
		}

		VideoEncoder explicit = parseExplicitEncoder(configured);
		if (explicit != null) {
			if (isEncoderUsable(explicit)) {
				log.info("Using configured hardware video encoder: {}", explicit.codecName());
				return explicit;
			}
			log.warn(
					"Configured hardware encoder '{}' is unavailable; falling back to libx264",
					explicit.codecName()
			);
			return VideoEncoder.LIBX264;
		}

		List<VideoEncoder> candidates = candidateOrderForCurrentOs();
		for (VideoEncoder candidate : candidates) {
			if (isEncoderUsable(candidate)) {
				log.info("Auto-detected hardware video encoder: {}", candidate.codecName());
				return candidate;
			}
		}

		log.info(
				"No usable GPU encoder detected; using software libx264 (threads={})",
				transcodeProperties.resolvedSoftwareThreads()
		);
		return VideoEncoder.LIBX264;
	}

	private List<VideoEncoder> candidateOrderForCurrentOs() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		if (os.contains("win")) {
			return List.of(VideoEncoder.NVENC, VideoEncoder.QSV, VideoEncoder.AMF);
		}
		if (os.contains("linux")) {
			return List.of(VideoEncoder.NVENC, VideoEncoder.QSV, VideoEncoder.VAAPI, VideoEncoder.AMF);
		}
		return List.of(VideoEncoder.NVENC, VideoEncoder.QSV);
	}

	private VideoEncoder parseExplicitEncoder(String configured) {
		return switch (configured) {
			case "nvenc", "h264_nvenc" -> VideoEncoder.NVENC;
			case "qsv", "h264_qsv" -> VideoEncoder.QSV;
			case "amf", "h264_amf" -> VideoEncoder.AMF;
			case "vaapi", "h264_vaapi" -> VideoEncoder.VAAPI;
			default -> null;
		};
	}

	private boolean isEncoderUsable(VideoEncoder encoder) {
		if (encoder == VideoEncoder.VAAPI && !Files.exists(VAAPI_RENDER_NODE)) {
			return false;
		}
		List<String> command = buildProbeCommand(encoder);
		ProcessExecutor.ProcessResult result = processExecutor.execute(command, PROBE_TIMEOUT);
		return result.isSuccess();
	}

	private List<String> buildProbeCommand(VideoEncoder encoder) {
		if (encoder == VideoEncoder.VAAPI) {
			return List.of(
					ffmpegProperties.ffmpegPath(),
					"-hide_banner",
					"-loglevel", "error",
					"-vaapi_device", VAAPI_RENDER_NODE.toString(),
					"-f", "lavfi",
					"-i", "color=c=black:s=640x360:r=24:d=0.1",
					"-frames:v", "1",
					"-vf", "format=nv12,hwupload",
					"-c:v", encoder.codecName(),
					"-f", "null",
					"-"
			);
		}
		return List.of(
				ffmpegProperties.ffmpegPath(),
				"-hide_banner",
				"-loglevel", "error",
				"-f", "lavfi",
				"-i", "color=c=black:s=640x360:r=24:d=0.1",
				"-frames:v", "1",
				"-pix_fmt", "yuv420p",
				"-c:v", encoder.codecName(),
				"-f", "null",
				"-"
		);
	}
}
