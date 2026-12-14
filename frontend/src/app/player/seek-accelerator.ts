export const BASE_SEEK_STEP_SECONDS = 10;

export function computeAcceleratedStepSeconds(holdDurationMs: number): number {
  if (holdDurationMs >= 3500) {
    return 60;
  }
  if (holdDurationMs >= 1500) {
    return 30;
  }
  return BASE_SEEK_STEP_SECONDS;
}

export function formatPlaybackTimestamp(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) {
    return '00:00';
  }
  const total = Math.floor(seconds);
  const hours = Math.floor(total / 3600);
  const mins = Math.floor((total % 3600) / 60);
  const secs = total % 60;

  if (hours > 0) {
    return `${hours}:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`;
  }
  return `${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`;
}

export function formatSignedSeekDelta(deltaSeconds: number): string {
  const sign = deltaSeconds >= 0 ? '+' : '-';
  const abs = Math.round(Math.abs(deltaSeconds));
  if (abs < 60) {
    return `${sign}${abs}s`;
  }
  const mins = Math.floor(abs / 60);
  const secs = abs % 60;
  return secs > 0 ? `${sign}${mins}m ${secs}s` : `${sign}${mins}m`;
}
