import {
  computeAcceleratedStepSeconds,
  formatPlaybackTimestamp,
  formatSignedSeekDelta,
} from './seek-accelerator';

describe('seek-accelerator', () => {
  it('accelerates step size smoothly based on hold duration', () => {
    expect(computeAcceleratedStepSeconds(0)).toBe(10);
    expect(computeAcceleratedStepSeconds(1499)).toBe(10);
    expect(computeAcceleratedStepSeconds(1500)).toBe(30);
    expect(computeAcceleratedStepSeconds(3499)).toBe(30);
    expect(computeAcceleratedStepSeconds(3500)).toBe(60);
    expect(computeAcceleratedStepSeconds(8000)).toBe(60);
  });

  it('formats playback timestamps in mm:ss and h:mm:ss', () => {
    expect(formatPlaybackTimestamp(0)).toBe('00:00');
    expect(formatPlaybackTimestamp(65)).toBe('01:05');
    expect(formatPlaybackTimestamp(3661)).toBe('1:01:01');
    expect(formatPlaybackTimestamp(-5)).toBe('00:00');
    expect(formatPlaybackTimestamp(Number.NaN)).toBe('00:00');
  });

  it('formats signed seek deltas concisely', () => {
    expect(formatSignedSeekDelta(10)).toBe('+10s');
    expect(formatSignedSeekDelta(-30)).toBe('-30s');
    expect(formatSignedSeekDelta(90)).toBe('+1m 30s');
    expect(formatSignedSeekDelta(-120)).toBe('-2m');
  });
});
