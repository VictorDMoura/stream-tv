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

    expect(applyCueAdjustments(track, 500, 'bottom')).toBe(2);
    expect(cue1.startTime).toBeCloseTo(10.5, 3);
    expect(cue1.endTime).toBeCloseTo(14.0, 3);

    // Adjusting again shifts from original snapshot (10s), NOT cumulatively from 10.5s
    applyCueAdjustments(track, -1500, 'bottom');
    expect(cue1.startTime).toBeCloseTo(8.5, 3);
    expect(cue1.endTime).toBeCloseTo(12.0, 3);
    expect(cue2.startTime).toBe(0);
    expect(cue2.endTime).toBeCloseTo(0.5, 3);

    // Resetting offset restores exact original timing
    applyCueAdjustments(track, 0, 'bottom');
    expect(cue1.startTime).toBe(10);
    expect(cue1.endTime).toBe(13.5);
    expect(cue2.startTime).toBe(1.0);
    expect(cue2.endTime).toBe(2.0);
  });

  it('applies vertical screen position percentage and restores native bottom placement', () => {
    const cue: MockCue = { startTime: 20, endTime: 23, line: 'auto', snapToLines: true };
    const track = createTrack([cue]);

    applyCueAdjustments(track, 0, 'top');
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(6);

    applyCueAdjustments(track, 0, 'middle');
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(48);

    applyCueAdjustments(track, 0, 'raised');
    expect(cue.snapToLines).toBe(false);
    expect(cue.line).toBe(72);

    applyCueAdjustments(track, 0, 'bottom');
    expect(cue.snapToLines).toBe(true);
    expect(cue.line).toBe('auto');
  });
});
