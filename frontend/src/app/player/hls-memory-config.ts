import type { HlsConfig } from 'hls.js';

export interface HlsMemoryContext {
  userAgent: string;
  deviceMemoryGb?: number;
  videoHeight?: number | null;
  startPosition?: number | null;
}

const UHD_MIN_HEIGHT = 1440;
const LOW_RAM_THRESHOLD_GB = 4;

export function isMemoryConstrainedClient(userAgent: string, deviceMemoryGb?: number): boolean {
  const ua = userAgent.toLowerCase();
  if (
    ua.includes('web0s') ||
    ua.includes('webos') ||
    ua.includes('netcast') ||
    ua.includes('smarttv') ||
    ua.includes('tizen')
  ) {
    return true;
  }
  return (
    typeof deviceMemoryGb === 'number' &&
    Number.isFinite(deviceMemoryGb) &&
    deviceMemoryGb <= LOW_RAM_THRESHOLD_GB
  );
}

export function buildLowMemoryHlsConfig(context: HlsMemoryContext): Partial<HlsConfig> {
  const constrained = isMemoryConstrainedClient(context.userAgent, context.deviceMemoryGb);
  const isUhd = (context.videoHeight ?? 0) >= UHD_MIN_HEIGHT;

  if (constrained) {
    return {
      enableWorker: true,
      backBufferLength: isUhd ? 6 : 8,
      maxBufferLength: isUhd ? 10 : 14,
      maxMaxBufferLength: isUhd ? 16 : 22,
      maxBufferSize: (isUhd ? 14 : 18) * 1_000_000,
      frontBufferFlushThreshold: isUhd ? 20 : 28,
      startPosition: context.startPosition ?? -1,
    };
  }

  if (isUhd) {
    return {
      enableWorker: true,
      backBufferLength: 10,
      maxBufferLength: 16,
      maxMaxBufferLength: 24,
      maxBufferSize: 28 * 1_000_000,
      frontBufferFlushThreshold: 32,
      startPosition: context.startPosition ?? -1,
    };
  }

  return {
    enableWorker: true,
    backBufferLength: 15,
    maxBufferLength: 20,
    maxMaxBufferLength: 30,
    maxBufferSize: 30 * 1_000_000,
    frontBufferFlushThreshold: 40,
    startPosition: context.startPosition ?? -1,
  };
}
