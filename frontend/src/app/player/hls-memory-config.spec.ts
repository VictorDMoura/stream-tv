import { buildLowMemoryHlsConfig, isMemoryConstrainedClient } from './hls-memory-config';

describe('hls-memory-config', () => {
  it('detects LG webOS and low-memory browsers as memory constrained', () => {
    expect(isMemoryConstrainedClient('Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36')).toBe(
      true,
    );
    expect(isMemoryConstrainedClient('Mozilla/5.0 (Windows NT 10.0)', 4)).toBe(true);
    expect(isMemoryConstrainedClient('Mozilla/5.0 (Windows NT 10.0)', 16)).toBe(false);
  });

  it('applies tight MSE buffer budgets for 4K playback on LG webOS Smart TVs', () => {
    const config = buildLowMemoryHlsConfig({
      userAgent: 'Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36',
      videoHeight: 2160,
      startPosition: 420,
    });

    expect(config.backBufferLength).toBe(6);
    expect(config.maxBufferLength).toBe(10);
    expect(config.maxMaxBufferLength).toBe(16);
    expect(config.maxBufferSize).toBe(14_000_000);
    expect(config.frontBufferFlushThreshold).toBe(20);
    expect(config.startPosition).toBe(420);
  });

  it('caps buffers conservatively on desktop 4K and 1080p compared to hls.js defaults', () => {
    const desktop4k = buildLowMemoryHlsConfig({
      userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',
      deviceMemoryGb: 16,
      videoHeight: 2160,
      startPosition: null,
    });
    expect(desktop4k.backBufferLength).toBe(10);
    expect(desktop4k.maxBufferLength).toBe(16);
    expect(desktop4k.maxBufferSize).toBe(28_000_000);
    expect(desktop4k.startPosition).toBe(-1);

    const desktop1080p = buildLowMemoryHlsConfig({
      userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',
      deviceMemoryGb: 16,
      videoHeight: 1080,
    });
    expect(desktop1080p.backBufferLength).toBe(15);
    expect(desktop1080p.maxBufferLength).toBe(20);
    expect(desktop1080p.maxMaxBufferLength).toBe(30);
    expect(desktop1080p.maxBufferSize).toBe(30_000_000);
  });
});
