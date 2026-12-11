package com.victordmoura.streamtv.hls;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.media.MediaProbeInfo;
import org.springframework.stereotype.Component;

@Component
public class HlsCommandBuilder {

	private final FfmpegProperties properties;

	public HlsCommandBuilder(FfmpegProperties properties) {
		this.properties = properties;
	}

	public List<String> buildCommand(
			Path inputFile,
			MediaProbeInfo probeInfo,
			int audioIndex,
			Path sessionDir
	) {
		List<String> command = new ArrayList<>();
		command.add(properties.ffmpegPath());
		command.add("-v");
		command.add("warning");
		command.add("-y");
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

		if (canRemuxVideoDirectly(probeInfo)) {
			command.add("-c:v");
			command.add("copy");
		}
		else {
			command.add("-c:v");
			command.add("libx264");
			command.add("-preset");
			command.add("veryfast");
			command.add("-crf");
			command.add("22");
			command.add("-pix_fmt");
			command.add("yuv420p");
			command.add("-g");
			command.add("96");
			command.add("-keyint_min");
			command.add("96");
			command.add("-sc_threshold");
			command.add("0");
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
		command.add(String.valueOf(properties.hlsSegmentSeconds()));
		command.add("-hls_list_size");
		command.add("0");
		command.add("-hls_playlist_type");
		command.add("event");
		command.add("-hls_flags");
		command.add("independent_segments+temp_file");
		command.add("-hls_segment_filename");
		command.add(sessionDir.resolve("seg_%05d.ts").toString());
		command.add(sessionDir.resolve("index.m3u8").toString());

		return List.copyOf(command);
	}

	boolean canRemuxVideoDirectly(MediaProbeInfo probeInfo) {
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
