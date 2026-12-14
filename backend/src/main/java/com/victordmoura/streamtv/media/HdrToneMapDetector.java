package com.victordmoura.streamtv.media;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.TranscodeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class HdrToneMapDetector {

	private static final Logger log = LoggerFactory.getLogger(HdrToneMapDetector.class);
	private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(8);
	private static final Pattern VULKAN_GPU_PATTERN = Pattern.compile(
			"\\[Vulkan[^\\]]*\\]\\s+(\\d+):\\s+(.+)"
	);

	private final FfmpegProperties ffmpegProperties;
	private final TranscodeProperties transcodeProperties;
	private final ProcessExecutor processExecutor;
	private final AtomicReference<HdrToneMapPlan> cachedPrimary = new AtomicReference<>();
	private final AtomicReference<HdrToneMapPlan> cachedSoftware = new AtomicReference<>();

	public HdrToneMapDetector(
			FfmpegProperties ffmpegProperties,
			TranscodeProperties transcodeProperties,
			ProcessExecutor processExecutor
	) {
		this.ffmpegProperties = ffmpegProperties;
		this.transcodeProperties = transcodeProperties;
		this.processExecutor = processExecutor;
	}

	public static HdrToneMapDetector fixed(HdrToneMapPlan primaryPlan) {
		return fixed(primaryPlan, primaryPlan.mode() == HdrToneMapPlan.Mode.ZSCALE
				? primaryPlan
				: HdrToneMapPlan.none());
	}

	public static HdrToneMapDetector fixed(HdrToneMapPlan primaryPlan, HdrToneMapPlan softwarePlan) {
		HdrToneMapDetector detector = new HdrToneMapDetector(
				new FfmpegProperties("ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 2),
				TranscodeProperties.defaults(),
				(command, timeout) -> new ProcessExecutor.ProcessResult(1, "", "", false, true)
		);
		detector.cachedPrimary.set(primaryPlan != null ? primaryPlan : HdrToneMapPlan.none());
		detector.cachedSoftware.set(softwarePlan != null ? softwarePlan : HdrToneMapPlan.none());
		return detector;
	}

	public HdrToneMapPlan resolvePlan() {
		HdrToneMapPlan cached = cachedPrimary.get();
		if (cached != null) {
			return cached;
		}
		HdrToneMapPlan detected = detectPrimaryPlan();
		cachedPrimary.compareAndSet(null, detected);
		return cachedPrimary.get();
	}

	public HdrToneMapPlan resolveSoftwarePlan() {
		HdrToneMapPlan cached = cachedSoftware.get();
		if (cached != null) {
			return cached;
		}
		HdrToneMapPlan detected = detectSoftwarePlan();
		cachedSoftware.compareAndSet(null, detected);
		return cachedSoftware.get();
	}

	public HdrToneMapPlan resolvePreviewPlan(MediaProbeInfo probeInfo) {
		if (probeInfo == null || !probeInfo.isHdr()) {
			return HdrToneMapPlan.none();
		}
		if (probeInfo.dolbyVision()) {
			HdrToneMapPlan primary = resolvePlan();
			return primary.isEnabled() ? primary : resolveSoftwarePlan();
		}
		HdrToneMapPlan software = resolveSoftwarePlan();
		return software.isEnabled() ? software : resolvePlan();
	}

	public static void appendPreInputOptions(List<String> command, HdrToneMapPlan plan) {
		if (plan != null && plan.mode() == HdrToneMapPlan.Mode.LIBPLACEBO) {
			int deviceIndex = plan.vulkanDeviceIndex() != null ? plan.vulkanDeviceIndex() : 0;
			command.add("-init_hw_device");
			command.add("vulkan=vk:" + deviceIndex);
			command.add("-filter_hw_device");
			command.add("vk");
		}
	}

	public static String buildHlsFilter(
			HdrToneMapPlan plan,
			MediaProbeInfo probeInfo,
			String outputPixFmt
	) {
		String pixFmt = (outputPixFmt == null || outputPixFmt.isBlank()) ? "yuv420p" : outputPixFmt;
		if (plan == null || !plan.isEnabled()) {
			return null;
		}
		return switch (plan.mode()) {
			case LIBPLACEBO -> "hwupload,libplacebo=tonemapping=bt.2390:peak_detect=true:"
					+ "color_primaries=bt709:color_trc=bt709:colorspace=bt709:range=tv:format="
					+ pixFmt + ",hwdownload,format=" + pixFmt;
			case ZSCALE -> "zscale=tin=" + resolveInputTransfer(probeInfo)
					+ ":pin=bt2020:min=bt2020nc:t=linear:npl=100,format=gbrpf32le,"
					+ "zscale=p=bt709,tonemap=tonemap=hable:desat=0,"
					+ "zscale=t=bt709:m=bt709:r=tv,format=" + pixFmt;
			case NONE -> null;
		};
	}

	public static String buildPreviewFilter(
			HdrToneMapPlan plan,
			MediaProbeInfo probeInfo,
			int targetWidth
	) {
		if (plan == null || !plan.isEnabled()) {
			return "scale=" + targetWidth + ":-2";
		}
		return switch (plan.mode()) {
			case LIBPLACEBO -> "hwupload,libplacebo=w=" + targetWidth + ":h=-2:"
					+ "tonemapping=bt.2390:peak_detect=true:"
					+ "color_primaries=bt709:color_trc=bt709:colorspace=bt709:format=yuv420p,"
					+ "hwdownload,format=yuv420p";
			case ZSCALE -> "zscale=w=" + targetWidth + ":h=-2:tin="
					+ resolveInputTransfer(probeInfo)
					+ ":pin=bt2020:min=bt2020nc:t=linear:npl=100,format=gbrpf32le,"
					+ "zscale=p=bt709,tonemap=tonemap=hable:desat=0,"
					+ "zscale=t=bt709:m=bt709:r=tv,format=yuv420p";
			case NONE -> "scale=" + targetWidth + ":-2";
		};
	}

	private HdrToneMapPlan detectPrimaryPlan() {
		String configured = transcodeProperties.hdrTonemap();
		if ("off".equals(configured) || "none".equals(configured)) {
			log.info("HDR to SDR tone mapping disabled by configuration");
			return HdrToneMapPlan.none();
		}
		if ("zscale".equals(configured)) {
			HdrToneMapPlan sw = resolveSoftwarePlan();
			if (sw.isEnabled()) {
				log.info("Using configured HDR tone mapping pipeline: zscale+tonemap");
				return sw;
			}
			log.warn(
					"Configured HDR tone mapping 'zscale' is unavailable; "
							+ "disabling tone mapping"
			);
			return HdrToneMapPlan.none();
		}

		OptionalInt vulkanDevice = discoverPreferredVulkanDevice();
		if (vulkanDevice.isPresent() && isLibplaceboUsable(vulkanDevice.getAsInt())) {
			log.info(
					"Auto-detected GPU HDR/Dolby Vision tone mapping: "
							+ "libplacebo (vulkan device {})",
					vulkanDevice.getAsInt()
			);
			return HdrToneMapPlan.libplacebo(vulkanDevice.getAsInt());
		}

		HdrToneMapPlan software = resolveSoftwarePlan();
		if (software.isEnabled()) {
			log.info("Auto-detected HDR tone mapping fallback: zscale+tonemap");
			return software;
		}

		log.warn("No HDR tone mapping filter (libplacebo/zscale) available in FFmpeg");
		return HdrToneMapPlan.none();
	}

	private HdrToneMapPlan detectSoftwarePlan() {
		String configured = transcodeProperties.hdrTonemap();
		if ("off".equals(configured) || "none".equals(configured)) {
			return HdrToneMapPlan.none();
		}
		return isZscaleUsable() ? HdrToneMapPlan.zscale() : HdrToneMapPlan.none();
	}

	OptionalInt discoverPreferredVulkanDevice() {
		List<String> command = List.of(
				ffmpegProperties.ffmpegPath(),
				"-hide_banner",
				"-v", "verbose",
				"-init_hw_device", "vulkan",
				"-f", "lavfi",
				"-i", "color=c=black:s=64x64:r=24:d=0.1",
				"-frames:v", "1",
				"-f", "null",
				"-"
		);
		ProcessExecutor.ProcessResult result = processExecutor.execute(command, PROBE_TIMEOUT);
		if (!result.isSuccess()) {
			return OptionalInt.empty();
		}
		String combined = (result.stdout() != null ? result.stdout() : "")
				+ "\n"
				+ (result.stderr() != null ? result.stderr() : "");
		return OptionalInt.of(parsePreferredVulkanDevice(combined, transcodeProperties.videoEncoder()));
	}

	static int parsePreferredVulkanDevice(String output, String configuredEncoder) {
		if (output == null || output.isBlank()) {
			return 0;
		}
		List<VulkanDevice> devices = new ArrayList<>();
		for (String line : output.split("\\R")) {
			Matcher matcher = VULKAN_GPU_PATTERN.matcher(line.trim());
			if (matcher.find()) {
				int idx = Integer.parseInt(matcher.group(1));
				String desc = matcher.group(2).trim();
				devices.add(new VulkanDevice(idx, desc));
			}
		}
		if (devices.isEmpty()) {
			return 0;
		}

		String vendorHint = resolveVendorHint(configuredEncoder);
		if (vendorHint != null) {
			for (VulkanDevice dev : devices) {
				String lower = dev.description().toLowerCase(Locale.ROOT);
				if (lower.contains("(discrete)") && lower.contains(vendorHint)) {
					return dev.index();
				}
			}
		}
		for (VulkanDevice dev : devices) {
			if (dev.description().toLowerCase(Locale.ROOT).contains("(discrete)")) {
				return dev.index();
			}
		}
		return devices.getFirst().index();
	}

	private static String resolveVendorHint(String configuredEncoder) {
		if (configuredEncoder == null) {
			return null;
		}
		return switch (configuredEncoder.toLowerCase(Locale.ROOT)) {
			case "nvenc", "h264_nvenc" -> "nvidia";
			case "amf", "h264_amf" -> "amd";
			case "qsv", "h264_qsv" -> "intel";
			default -> null;
		};
	}

	private boolean isLibplaceboUsable(int vulkanDeviceIndex) {
		List<String> command = List.of(
				ffmpegProperties.ffmpegPath(),
				"-hide_banner",
				"-loglevel", "error",
				"-init_hw_device", "vulkan=vk:" + vulkanDeviceIndex,
				"-filter_hw_device", "vk",
				"-f", "lavfi",
				"-i", "color=c=black:s=64x64:r=24:d=0.1",
				"-frames:v", "1",
				"-vf", "format=yuv420p10le,hwupload,libplacebo=tonemapping=bt.2390:peak_detect=true:"
						+ "color_primaries=bt709:color_trc=bt709:colorspace=bt709:range=tv:"
						+ "format=yuv420p,hwdownload,format=yuv420p",
				"-f", "null",
				"-"
		);
		return processExecutor.execute(command, PROBE_TIMEOUT).isSuccess();
	}

	private boolean isZscaleUsable() {
		List<String> command = List.of(
				ffmpegProperties.ffmpegPath(),
				"-hide_banner",
				"-loglevel", "error",
				"-f", "lavfi",
				"-i", "color=c=black:s=64x64:r=24:d=0.1",
				"-frames:v", "1",
				"-vf", "format=yuv420p10le,zscale=tin=smpte2084:pin=bt2020:min=bt2020nc:"
						+ "t=linear:npl=100,format=gbrpf32le,zscale=p=bt709,"
						+ "tonemap=tonemap=hable:desat=0,"
						+ "zscale=t=bt709:m=bt709:r=tv,format=yuv420p",
				"-f", "null",
				"-"
		);
		return processExecutor.execute(command, PROBE_TIMEOUT).isSuccess();
	}

	private static String resolveInputTransfer(MediaProbeInfo probeInfo) {
		if (probeInfo != null && "arib-std-b67".equalsIgnoreCase(probeInfo.colorTransfer())) {
			return "arib-std-b67";
		}
		return "smpte2084";
	}

	private record VulkanDevice(int index, String description) {
	}
}
