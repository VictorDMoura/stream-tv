import { SUBTITLE_POSITION_LINE, SubtitlePosition } from '../preferences/user-preferences.models';

interface OriginalCueSnapshot {
  startTime: number;
  endTime: number;
  line: number | 'auto' | undefined;
  snapToLines: boolean | undefined;
}

interface PositionedCue extends TextTrackCue {
  line?: number | 'auto';
  snapToLines?: boolean;
}

const originalCueSnapshots = new WeakMap<TextTrackCue, OriginalCueSnapshot>();

export function applyCueAdjustments(
  track: TextTrack,
  offsetMs: number,
  position: SubtitlePosition,
): number {
  const cues = track.cues;
  if (!cues || cues.length === 0) {
    return 0;
  }

  const offsetSeconds = offsetMs / 1000;
  const targetLine = SUBTITLE_POSITION_LINE[position];
  let updated = 0;

  for (const rawCue of Array.from(cues)) {
    const cue = rawCue as PositionedCue;
    let snapshot = originalCueSnapshots.get(cue);
    if (!snapshot) {
      snapshot = {
        startTime: cue.startTime,
        endTime: cue.endTime,
        line: cue.line,
        snapToLines: cue.snapToLines,
      };
      originalCueSnapshots.set(cue, snapshot);
    }

    const rawEnd = snapshot.endTime + offsetSeconds;
    const nextStart = rawEnd <= 0 ? 0 : Math.max(0, snapshot.startTime + offsetSeconds);
    const nextEnd = rawEnd <= 0 ? 0.001 : Math.max(nextStart + 0.05, rawEnd);

    if (Math.abs(cue.startTime - nextStart) > 0.001) {
      cue.startTime = nextStart;
    }
    if (Math.abs(cue.endTime - nextEnd) > 0.001) {
      cue.endTime = nextEnd;
    }

    if ('line' in cue && 'snapToLines' in cue) {
      if (targetLine === null) {
        cue.snapToLines = snapshot.snapToLines ?? true;
        cue.line = snapshot.line ?? 'auto';
      } else {
        cue.snapToLines = false;
        cue.line = targetLine;
      }
    }
    updated++;
  }

  return updated;
}
