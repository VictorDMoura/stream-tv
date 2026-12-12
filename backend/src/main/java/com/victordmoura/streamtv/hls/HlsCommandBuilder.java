package com.victordmoura.streamtv.hls;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.TranscodeProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.victordmoura.streamtv.media.MediaProbeInfo;

@Component
public class HlsCommandBuilder {

	private static final String VAAPI_RENDER_NODE = "/dev/dri/renderD128";

	private final FfmpegProperties properties;
	private final TranscodeProperties transcodeProperties;
	private final VideoEncoderDetector encoderDetector;

	@Autowired
	public HlsCommandBuilder(
			FfmpegProperties properties,
			TranscodeProperties transcodeProperties,
			VideoEncoderDetector encoderDetector
	) {
		this.properties = properties;
		this.transcodeProperties = transcodeProperties;
		this.encoderDetector = encoderDetector;
	}

	HlsCommandBuilder(FfmpegProperties properties) {
		this(properties, TranscodeProperties.defaults(), fixedCpuDetector(properties));
	}

	private static VideoEncoderDetector fixedCpuDetector(FfmpegProperties properties) {
		return new VideoEncoderDetector(
				properties,
				new TranscodeProperties("cpu", 0, 1.5, 16),
				(command, timeout) -> new com.victordmoura.streamtv.media.ProcessExecutor.ProcessResult(
						1, "", "", false, true
				)
		);
	}

	public List<String> buildCommand(
			Path inputFile,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir
	) {
		return buildCommand(inputFile, probeInfo, audioIndex, sessionDir, 0, "index.m3u8");
	}

	public List<String> buildCommand(
			Path inputFile,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir,
			int startSegment,
			String playlistFileName
	) {
		boolean remux = canRemuxVideoDirectly(probeInfo);
		VideoEncoder encoder = remux ? VideoEncoder.LIBX264 : encoderDetector.resolveEncoder();
		int segmentSeconds = properties.hlsSegmentSeconds();
		long startSeconds = Math.max(0L, (long) startSegment * segmentSeconds);

		List<String> command = new ArrayList<>();
		command.add(properties.ffmpegPath());
		command.add("-hide_banner");
		command.add("-v");
		command.add("warning");
		command.add("-y");

		if (!remux) {
			appendPreInputTranscodeOptions(command, encoder);
		}
		if (startSeconds > 0L) {
			command.add("-ss");
			command.add(String.valueOf(startSeconds));
		}

		command.add("-i");
		command.add(inputFile.toString());

		command.add("-map");
		command.add("0:v:0");
		if (hasAudioTrack(probeInfo, audioIndex)) {
			command.add("-map");
			command.add("0:a:" + audioIndex);
		}
		else {
			command.add("-map");
			command.add("0:a:0?");
		}

		if (remux) {
			command.add("-c:v");
			command.add("copy");
		}
		else {
			appendVideoEncodeOptions(command, encoder, segmentSeconds);
		}

		command.add("-c:a");
		command.add("aac");
		command.add("-ac");
		command.add("2");
		command.add("-ar");
		command.add("48000");
		command.add("-b:a");
		command.add("192k");

		command.add("-sn");
		command.add("-f");
		command.add("hls");
		command.add("-hls_time");
		command.add(String.valueOf(segmentSeconds));
		command.add("-hls_list_size");
		command.add("0");
		if (remux) {
			command.add("-hls_playlist_type");
			command.add("event");
		}
		command.add("-hls_flags");
		command.add("independent_segments+temp_file");
		if (!remux) {
			command.add("-muxdelay");
			command.add("0");
			command.add("-muxpreload");
			command.add("0");
		}
		if (startSegment > 0) {
			command.add("-start_number");
			command.add(String.valueOf(startSegment));
			command.add("-output_ts_offset");
			command.add(String.valueOf(startSeconds));
		}
		command.add("-hls_segment_filename");
		command.add(sessionDir.resolve("seg_%05d.ts").toString());
		command.add(sessionDir.resolve(playlistFileName).toString());

		return List.copyOf(command);
	}

	private void appendPreInputTranscodeOptions(List<String> command, VideoEncoder encoder) {
		if (encoder == VideoEncoder.NVENC) {
			command.add("-hwaccel");
			command.add("auto");
		}
		else if (encoder == VideoEncoder.VAAPI) {
			command.add("-vaapi_device");
			command.add(VAAPI_RENDER_NODE);
		}
		else if (encoder == VideoEncoder.LIBX264) {
			command.add("-threads");
			command.add(String.valueOf(transcodeProperties.resolvedSoftwareThreads()));
		}

		if (transcodeProperties.readrate() > 0.0) {
			command.add("-readrate");
			command.add(String.format(Locale.ROOT, "%.2f", transcodeProperties.readrate()));
			if (transcodeProperties.readrateBurstSeconds() > 0) {
				command.add("-readrate_initial_burst");
				command.add(String.valueOf(transcodeProperties.readrateBurstSeconds()));
			}
		}
	}

	private void appendVideoEncodeOptions(
			List<String> command,
			VideoEncoder encoder,
			int segmentSeconds
	) {
		String keyframeExpr = "expr:gte(t,n_forced*" + segmentSeconds + ")";
		switch (encoder) {
			case NVENC -> {
				command.add("-c:v");
				command.add("h264_nvenc");
				command.add("-preset");
				command.add("p4");
				command.add("-rc");
				command.add("vbr");
				command.add("-cq");
				command.add("23");
				command.add("-forced-idr");
				command.add("1");
				command.add("-no-scenecut");
				command.add("1");
				command.add("-pix_fmt");
				command.add("yuv420p");
				command.add("-force_key_frames");
				command.add(keyframeExpr);
			}
			case QSV -> {
				command.add("-c:v");
				command.add("h264_qsv");
				command.add("-preset");
				command.add("veryfast");
				command.add("-global_quality");
				command.add("23");
				command.add("-forced-idr");
				command.add("1");
				command.add("-pix_fmt");
				command.add("yuv420p");
				command.add("-force_key_frames");
				command.add(keyframeExpr);
			}
			case AMF -> {
				command.add("-c:v");
				command.add("h264_amf");
				command.add("-quality");
				command.add("balanced");
				command.add("-rc");
				command.add("cqp");
				command.add("-qp_i");
				command.add("23");
				command.add("-qp_p");
				command.add("23");
				command.add("-pix_fmt");
				command.add("yuv420p");
				command.add("-force_key_frames");
				command.add(keyframeExpr);
			}
			case VAAPI -> {
				command.add("-vf");
				command.add("format=nv12,hwupload");
				command.add("-c:v");
				command.add("h264_vaapi");
				command.add("-qp");
				command.add("23");
				command.add("-force_key_frames");
				command.add(keyframeExpr);
			}
			case LIBX264 -> {
				command.add("-c:v");
				command.add("libx264");
				command.add("-preset");
				command.add("superfast");
				command.add("-crf");
				command.add("23");
				command.add("-threads");
				command.add(String.valueOf(transcodeProperties.resolvedSoftwareThreads()));
				command.add("-pix_fmt");
				command.add("yuv420p");
				command.add("-force_key_frames");
				command.add(keyframeExpr);
				command.add("-sc_threshold");
				command.add("0");
			}
		}
	}

	public boolean canRemuxVideoDirectly(MediaProbeInfo probeInfo) {
		if (probeInfo == null || probeInfo.videoCodec() == null) {
			return false;
		}
		String codec = probeInfo.videoCodec().toLowerCase(Locale.ROOT);
		if (!"h264".equals(codec)) {
			return false;
		}
		String pixFmt = probeInfo.pixelFormat();
		if (pixFmt == null || pixFmt.isBlank()) {
			return true;
		}
		String normalized = pixFmt.toLowerCase(Locale.ROOT);
		return "yuv420p".equals(normalized) || "yuvj420p".equals(normalized);
	}

	private boolean hasAudioTrack(MediaProbeInfo probeInfo, int audioIndex) {
		return probeInfo != null
				&& audioIndex >= 0
				&& audioIndex < probeInfo.audioTracks().size();
	}
}
