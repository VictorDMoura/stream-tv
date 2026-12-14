package com.victordmoura.streamtv.media;

public record HdrToneMapPlan(Mode mode, Integer vulkanDeviceIndex) {

	public enum Mode {
		LIBPLACEBO,
		ZSCALE,
		NONE
	}

	public static HdrToneMapPlan libplacebo(int vulkanDeviceIndex) {
		return new HdrToneMapPlan(Mode.LIBPLACEBO, Math.max(0, vulkanDeviceIndex));
	}

	public static HdrToneMapPlan zscale() {
		return new HdrToneMapPlan(Mode.ZSCALE, null);
	}

	public static HdrToneMapPlan none() {
		return new HdrToneMapPlan(Mode.NONE, null);
	}

	public boolean isEnabled() {
		return mode != Mode.NONE;
	}
}
