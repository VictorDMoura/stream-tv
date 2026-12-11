import { formatDuration, formatFileSize } from './formatters';

describe('formatters', () => {
  it('formats byte sizes across units', () => {
    expect(formatFileSize(512)).toBe('512 B');
    expect(formatFileSize(2_097_152)).toBe('2.00 MB');
    expect(formatFileSize(1_932_735_283)).toBe('1.80 GB');
  });

  it('formats durations into human-readable labels', () => {
    expect(formatDuration(null)).toBe('');
    expect(formatDuration(0)).toBe('');
    expect(formatDuration(125)).toBe('2m 05s');
    expect(formatDuration(7325)).toBe('2h 02m');
  });
});
