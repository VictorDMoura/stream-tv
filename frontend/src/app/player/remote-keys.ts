export const WEBOS_KEY_CODES = {
  PAUSE: 19,
  RED: 403,
  GREEN: 404,
  YELLOW: 405,
  BLUE: 406,
  REWIND: 412,
  PLAY: 415,
  FAST_FORWARD: 417,
  BACK: 461,
} as const;

export function isBackKey(event: KeyboardEvent): boolean {
  return (
    event.key === 'Escape' ||
    event.key === 'Backspace' ||
    event.key === 'GoBack' ||
    event.keyCode === WEBOS_KEY_CODES.BACK
  );
}

export function isRedKey(event: KeyboardEvent): boolean {
  return event.key === 'ColorF0Red' || event.key === 'Red' || event.keyCode === WEBOS_KEY_CODES.RED;
}

export function isGreenKey(event: KeyboardEvent): boolean {
  return (
    event.key === 'ColorF1Green' || event.key === 'Green' || event.keyCode === WEBOS_KEY_CODES.GREEN
  );
}

export function isYellowKey(event: KeyboardEvent): boolean {
  return (
    event.key === 'ColorF2Yellow' ||
    event.key === 'Yellow' ||
    event.keyCode === WEBOS_KEY_CODES.YELLOW
  );
}

export function isBlueKey(event: KeyboardEvent): boolean {
  return (
    event.key === 'ColorF3Blue' || event.key === 'Blue' || event.keyCode === WEBOS_KEY_CODES.BLUE
  );
}
