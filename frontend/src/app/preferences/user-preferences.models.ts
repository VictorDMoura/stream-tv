export type SubtitleColor = 'white' | 'yellow' | 'ice' | 'green';
export type SubtitleSize = 'small' | 'medium' | 'large' | 'xlarge';
export type SubtitleBackground = 'none' | 'soft' | 'dark' | 'opaque';
export type PreferredAudioLanguage = 'auto' | 'por' | 'eng' | 'jpn' | 'spa';
export type PreferredSubtitleLanguage = 'auto' | 'off' | 'pt-br' | 'por' | 'eng' | 'spa';

export const MIN_SUBTITLE_VERTICAL_POSITION = 2;
export const MAX_SUBTITLE_VERTICAL_POSITION = 88;
export const DEFAULT_SUBTITLE_VERTICAL_POSITION = 8;

export interface UserPreferences {
  subtitleColor: SubtitleColor;
  subtitleSize: SubtitleSize;
  subtitleBackground: SubtitleBackground;
  preferredAudioLanguage: PreferredAudioLanguage;
  preferredSubtitleLanguage: PreferredSubtitleLanguage;
  subtitleVerticalPosition: number;
}

export interface PlaybackProgress {
  mediaId: string;
  positionSeconds: number;
  durationSeconds: number;
  audioIndex: number | null;
  subtitleId: string | null;
  subtitleOffsetMs?: number;
  completed: boolean;
  updatedAt: string;
}

export interface UpdateProgressRequest {
  positionSeconds: number;
  durationSeconds: number;
  audioIndex: number | null;
  subtitleId: string | null;
  subtitleOffsetMs?: number;
}

export interface PreferenceOption<T extends string> {
  value: T;
  label: string;
  swatch?: string;
}

export const DEFAULT_USER_PREFERENCES: UserPreferences = {
  subtitleColor: 'white',
  subtitleSize: 'medium',
  subtitleBackground: 'dark',
  preferredAudioLanguage: 'auto',
  preferredSubtitleLanguage: 'auto',
  subtitleVerticalPosition: DEFAULT_SUBTITLE_VERTICAL_POSITION,
};

export function clampSubtitleVerticalPosition(value: number): number {
  if (!Number.isFinite(value)) {
    return DEFAULT_SUBTITLE_VERTICAL_POSITION;
  }
  return Math.max(
    MIN_SUBTITLE_VERTICAL_POSITION,
    Math.min(MAX_SUBTITLE_VERTICAL_POSITION, Math.round(value)),
  );
}

/** Converts height-from-bottom (2..88%) to WebVTT cue.line (percentage from top). */
export function subtitleHeightToCueLine(verticalPosition: number): number | null {
  const clamped = clampSubtitleVerticalPosition(verticalPosition);
  if (clamped === DEFAULT_SUBTITLE_VERTICAL_POSITION) {
    return null;
  }
  return Math.max(4, Math.min(92, 96 - clamped));
}

export const SUBTITLE_OFFSET_STEP_MS = 250;
export const SUBTITLE_OFFSET_LIMIT_MS = 30_000;

export function clampSubtitleOffset(offsetMs: number): number {
  if (!Number.isFinite(offsetMs)) {
    return 0;
  }
  return Math.max(
    -SUBTITLE_OFFSET_LIMIT_MS,
    Math.min(SUBTITLE_OFFSET_LIMIT_MS, Math.round(offsetMs)),
  );
}

export function formatSubtitleOffset(offsetMs: number): string {
  if (offsetMs === 0) {
    return 'Sincronizada (0,0s)';
  }
  const seconds = (Math.abs(offsetMs) / 1000).toFixed(2).replace(/0$/, '').replace('.', ',');
  return offsetMs > 0 ? `+${seconds}s (atrasada)` : `-${seconds}s (adiantada)`;
}

export const SUBTITLE_COLOR_OPTIONS: PreferenceOption<SubtitleColor>[] = [
  { value: 'white', label: 'Branco', swatch: '#ffffff' },
  { value: 'yellow', label: 'Amarelo', swatch: '#facc15' },
  { value: 'ice', label: 'Azul gelo', swatch: '#7dd3fc' },
  { value: 'green', label: 'Verde', swatch: '#86efac' },
];

export const SUBTITLE_SIZE_OPTIONS: PreferenceOption<SubtitleSize>[] = [
  { value: 'small', label: 'Pequena' },
  { value: 'medium', label: 'Média' },
  { value: 'large', label: 'Grande' },
  { value: 'xlarge', label: 'Extra grande' },
];

export const SUBTITLE_BG_OPTIONS: PreferenceOption<SubtitleBackground>[] = [
  { value: 'none', label: 'Sem fundo' },
  { value: 'soft', label: 'Suave' },
  { value: 'dark', label: 'Escuro' },
  { value: 'opaque', label: 'Preto sólido' },
];

export const AUDIO_LANGUAGE_OPTIONS: PreferenceOption<PreferredAudioLanguage>[] = [
  { value: 'auto', label: 'Automático' },
  { value: 'por', label: 'Português' },
  { value: 'eng', label: 'Inglês' },
  { value: 'jpn', label: 'Japonês' },
  { value: 'spa', label: 'Espanhol' },
];

export const SUBTITLE_LANGUAGE_OPTIONS: PreferenceOption<PreferredSubtitleLanguage>[] = [
  { value: 'auto', label: 'Automático' },
  { value: 'off', label: 'Desativada' },
  { value: 'pt-br', label: 'Português (BR)' },
  { value: 'por', label: 'Português' },
  { value: 'eng', label: 'Inglês' },
  { value: 'spa', label: 'Espanhol' },
];

export function matchesLanguagePreference(
  trackLanguage: string | null | undefined,
  trackLabel: string | null | undefined,
  preferred: string,
): boolean {
  const normPref = preferred.trim().toLowerCase();
  const lang = (trackLanguage ?? '').trim().toLowerCase();
  const label = (trackLabel ?? '').trim().toLowerCase();

  if (normPref === 'pt-br') {
    return (
      lang.includes('pt-br') ||
      lang.includes('pob') ||
      label.includes('pt-br') ||
      label.includes('brazil') ||
      label.includes('brasil') ||
      lang === 'por' ||
      lang === 'pt'
    );
  }
  if (normPref === 'por') {
    return (
      lang === 'por' ||
      lang.startsWith('pt') ||
      label.includes('portugu') ||
      label.includes('dublado')
    );
  }
  if (normPref === 'eng') {
    return (
      lang === 'eng' || lang.startsWith('en') || label.includes('english') || label.includes('ingl')
    );
  }
  if (normPref === 'jpn') {
    return (
      lang === 'jpn' || lang.startsWith('ja') || label.includes('japan') || label.includes('japon')
    );
  }
  if (normPref === 'spa') {
    return (
      lang === 'spa' || lang.startsWith('es') || label.includes('span') || label.includes('espan')
    );
  }
  return false;
}
