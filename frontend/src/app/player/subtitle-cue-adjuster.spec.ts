import { DEFAULT_SUBTITLE_VERTICAL_POSITION } from '../preferences/user-preferences.models';
import { applyCueAdjustments } from './subtitle-cue-adjuster';

interface MockCue {
  startTime: number;
  endTime: number;
  line: number | 'auto';
  snapToLines: boolean;
}

function createTrack(cues: MockCue[]): TextTrack {
  return {
    cues: cues as unknown as TextTrackCueList,
  } as TextTrack;
}

describe('applyCueAdjustments', () => {
  it('shifts cue timing relative to original timestamps without drift and restores on reset', () => {
    const cue1: MockCue = { startTime: 10, endTime: 13.5, line: 'auto', snapToLines: true };
    const cue2: MockCue = { startTime: 1.0, endTime: 2.0, line: 'auto', snapToLines: true };
    const track = createTrack([cue1, cue2]);

    expect(applyCueAdjustments(track, 500, DEFAULT_SUBTITLE_VERTICAL_POSITION)).toBe(2);
    expect(cue1.startTime).toBeCloseTo(10.5, 3);
    expect(cue1.endTime).toBeCloseTo(14.0, 3);

    // Adjusting again shifts from original snapshot (10s), NOT cumulatively from 10.5s
    applyCueAdjustments(track, -1500, DEFAULT_SUBTITLE_VERTICAL_POSITION);
    expect(cue1.startTime).toBeCloseTo(8.5, 3);
    expect(cue1.endTime).toBeCloseTo(12.0, 3);
    expect(cue2.startTime).toBe(0);
    expect(cue2.endTime).toBeCloseTo(0.5, 3);

    // Resetting offset restores exact original timing
    applyCueAdjustments(track, 0, DEFAULT_SUBTITLE_VERTICAL_POSITION);
    expect(cue1.startTime).toBe(10);
    expect(cue1.endTime).toBe(13.5);
    expect(cue2.startTime).toBe(1.0);
    expect(cue2.endTime).toBe(2.0);
  });

  it('applies continuous vertical height percentage and restores native bottom placement at default', () => {
    const cue: MockCue = { startTime: 20, endTime: 23, line: 'auto', snapToLines: true };
    const track = createTrack([cue]);

    applyCueAdjustments(track, 0, 88);
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(8);

    applyCueAdjustments(track, 0, 50);
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(46);

    applyCueAdjustments(track, 0, 24);
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(72);

    applyCueAdjustments(track, 0, DEFAULT_SUBTITLE_VERTICAL_POSITION);
    expect(cue.snapToLines).toBe(true);
    expect(cue.line).toBe('auto');
  });

  it('skips untouched cues on neutral default settings without mutating them', () => {
    const cue: MockCue = { startTime: 5, endTime: 8, line: 'auto', snapToLines: true };
    const track = createTrack([cue]);

    expect(applyCueAdjustments(track, 0, DEFAULT_SUBTITLE_VERTICAL_POSITION)).toBe(0);
    expect(cue.startTime).toBe(5);
    expect(cue.endTime).toBe(8);
    expect(cue.line).toBe('auto');
  });
});
