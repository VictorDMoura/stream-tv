package com.victordmoura.streamtv.media;

import java.util.List;

import com.victordmoura.streamtv.config.FfmpegProperties;
import com.victordmoura.streamtv.config.TranscodeProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HdrToneMapDetectorTest {

	private final FfmpegProperties ffmpegProps = new FfmpegProperties(
			"ffmpeg", "ffprobe", "cache", 15, 60, 4, 20, 2
	);

	@Test
	void selectsDiscreteGpuFromVulkanDeviceListing() {
		String verboseLog = """
				[Vulkan @ 000001] GPU listing:
				[Vulkan @ 000001]     0: Intel RaptorLake Mobile (integrated) (0xa78b)
				[Vulkan @ 000001]     1: NVIDIA GeForce RTX 3050 Laptop (discrete) (0x25ec)
				""";

		assertThat(HdrToneMapDetector.parsePreferredVulkanDevice(verboseLog, "auto")).isEqualTo(1);
		assertThat(HdrToneMapDetector.parsePreferredVulkanDevice(verboseLog, "nvenc")).isEqualTo(1);
		assertThat(HdrToneMapDetector.parsePreferredVulkanDevice("", "auto")).isEqualTo(0);
	}

	@Test
	void detectsLibplaceboOnDiscreteVulkanDeviceAndFallsBackToZscaleWhenUnavailable() {
		String vulkanOut = """
				[Vulkan @ 01] GPU listing:
				[Vulkan @ 01]     0: Intel Integrated (integrated)
				[Vulkan @ 01]     1: NVIDIA RTX 3050 (discrete)
				""";
		ProcessExecutor placeboAvailable = (command, timeout) -> {
			if (command.contains("verbose")) {
				return new ProcessExecutor.ProcessResult(0, "", vulkanOut, false, false);
			}
			if (command.stream().anyMatch(arg -> arg.contains("libplacebo"))) {
				assertThat(command).containsSubsequence("-init_hw_device", "vulkan=vk:1");
				return new ProcessExecutor.ProcessResult(0, "", "", false, false);
			}
			return new ProcessExecutor.ProcessResult(0, "", "", false, false);
		};

		HdrToneMapDetector gpuDetector = new HdrToneMapDetector(
				ffmpegProps, TranscodeProperties.defaults(), placeboAvailable
		);
		HdrToneMapPlan gpuPlan = gpuDetector.resolvePlan();
		assertThat(gpuPlan.mode()).isEqualTo(HdrToneMapPlan.Mode.LIBPLACEBO);
		assertThat(gpuPlan.vulkanDeviceIndex()).isEqualTo(1);

		ProcessExecutor zscaleOnly = (command, timeout) -> {
			if (command.stream().anyMatch(arg -> arg.contains("zscale"))) {
				return new ProcessExecutor.ProcessResult(0, "", "", false, false);
			}
			return new ProcessExecutor.ProcessResult(1, "", "no vulkan", false, false);
		};
		HdrToneMapDetector cpuDetector = new HdrToneMapDetector(
				ffmpegProps, TranscodeProperties.defaults(), zscaleOnly
		);
		assertThat(cpuDetector.resolvePlan().mode()).isEqualTo(HdrToneMapPlan.Mode.ZSCALE);
	}

	@Test
	void respectsDisabledConfigAndChoosesOptimalPreviewPipeline() {
		TranscodeProperties disabledProps = new TranscodeProperties("auto", 0, 1.5, 16, "off", 15);
		HdrToneMapDetector offDetector = new HdrToneMapDetector(
				ffmpegProps,
				disabledProps,
				(command, timeout) -> {
					throw new AssertionError("Should not invoke FFmpeg when hdrTonemap is off");
				}
		);
		assertThat(offDetector.resolvePlan().mode()).isEqualTo(HdrToneMapPlan.Mode.NONE);
		assertThat(offDetector.resolveSoftwarePlan().mode()).isEqualTo(HdrToneMapPlan.Mode.NONE);

		HdrToneMapDetector dualDetector = HdrToneMapDetector.fixed(
				HdrToneMapPlan.libplacebo(1),
				HdrToneMapPlan.zscale()
		);
		MediaProbeInfo hdr10Only = new MediaProbeInfo(
				120.0, 3840, 2160, "hevc", "yuv420p10le",
				"smpte2084", "bt2020", "bt2020nc", false, List.of(), List.of()
		);
		MediaProbeInfo dolbyVision = new MediaProbeInfo(
				120.0, 3840, 2160, "hevc", "yuv420p10le",
				"smpte2084", "bt2020", "bt2020nc", true, List.of(), List.of()
		);
		MediaProbeInfo sdr = new MediaProbeInfo(
				120.0, 1920, 1080, "h264", "yuv420p", List.of(), List.of()
		);

		assertThat(dualDetector.resolvePreviewPlan(sdr).mode()).isEqualTo(HdrToneMapPlan.Mode.NONE);
		assertThat(dualDetector.resolvePreviewPlan(hdr10Only).mode()).isEqualTo(HdrToneMapPlan.Mode.ZSCALE);
		assertThat(dualDetector.resolvePreviewPlan(dolbyVision).mode())
				.isEqualTo(HdrToneMapPlan.Mode.LIBPLACEBO);
	}
}
