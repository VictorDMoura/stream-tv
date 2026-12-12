import { MediaItem } from './media.models';

export interface MediaCardView {
  item: MediaItem;
  displayTitle: string;
  year: string | null;
  badges: string[];
  folderLabel: string;
  toneClass: string;
}

export interface FolderCollection {
  key: string;
  name: string;
  itemCount: number;
  totalSizeBytes: number;
  items: MediaCardView[];
  toneClass: string;
}

const TONE_CLASSES = [
  'tone-obsidian-blue',
  'tone-obsidian-slate',
  'tone-obsidian-violet',
  'tone-obsidian-teal',
  'tone-obsidian-amber',
  'tone-obsidian-crimson',
];

const RELEASE_STOP_PATTERN =
  /\b(2160p|1080p|720p|480p|4k|uhd|web-?dl|webrip|bluray|bdrip|brrip|hdtv|remux|x264|x265|h264|h265|hevc|av1|10bit|10-bit|ddp\d|aac|opus|dual|dublado|legendado|5\s*1)\b/i;

export function toMediaCardView(item: MediaItem): MediaCardView {
  const raw = item.title || item.fileName;
  const badges = extractTechnicalBadges(raw, item.extension);
  const year = extractYear(raw);
  const displayTitle = cleanDisplayTitle(raw);
  const folderLabel = item.folder ? formatFolderLabel(item.folder) : 'Biblioteca';
  const toneKey = item.folder || displayTitle;

  return {
    item,
    displayTitle,
    year,
    badges,
    folderLabel,
    toneClass: pickToneClass(toneKey),
  };
}

export function buildFolderCollections(cards: MediaCardView[]): FolderCollection[] {
  const grouped = new Map<string, MediaCardView[]>();

  for (const card of cards) {
    const key = card.item.folder || '';
    const list = grouped.get(key);
    if (list) {
      list.push(card);
    } else {
      grouped.set(key, [card]);
    }
  }

  const collections: FolderCollection[] = [];
  for (const [key, groupCards] of grouped.entries()) {
    const sortedItems = [...groupCards].sort((a, b) =>
      a.displayTitle.localeCompare(b.displayTitle, undefined, {
        numeric: true,
        sensitivity: 'base',
      }),
    );
    const totalSizeBytes = sortedItems.reduce((sum, c) => sum + c.item.sizeBytes, 0);
    const name = key ? formatFolderLabel(key) : 'Raiz da biblioteca';

    collections.push({
      key,
      name,
      itemCount: sortedItems.length,
      totalSizeBytes,
      items: sortedItems,
      toneClass: pickToneClass(key || name),
    });
  }

  return collections.sort((a, b) => {
    if (a.key === '' && b.key !== '') {
      return 1;
    }
    if (a.key !== '' && b.key === '') {
      return -1;
    }
    return a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' });
  });
}

export function filterMediaCards(cards: MediaCardView[], query: string): MediaCardView[] {
  const normalized = query.trim().toLowerCase();
  if (!normalized) {
    return cards;
  }
  const tokens = normalized.split(/\s+/).filter(Boolean);

  return cards.filter((card) => {
    const haystack = [
      card.displayTitle,
      card.item.title,
      card.item.fileName,
      card.item.folder,
      card.year ?? '',
      ...card.badges,
    ]
      .join(' ')
      .toLowerCase();

    return tokens.every((token) => haystack.includes(token));
  });
}

function cleanDisplayTitle(raw: string): string {
  let cleaned = raw
    .replace(/\[[^\]]*]/g, ' ')
    .replace(/\((?:1080p|2160p|720p|bluray|webrip|web-dl|x264|x265|hevc|10bit)[^)]*\)/gi, ' ')
    .replace(/\s+/g, ' ')
    .trim();

  const stopMatch = RELEASE_STOP_PATTERN.exec(cleaned);
  if (stopMatch && stopMatch.index > 2) {
    cleaned = cleaned.slice(0, stopMatch.index);
  }

  cleaned = cleaned
    .replace(/\(\s*(?:19\d{2}|20\d{2})\s*\)\s*$/, '')
    .replace(/\s+(?:19\d{2}|20\d{2})\s*$/, '')
    .replace(/[\s\-_.:]+$/g, '')
    .replace(/^[\s\-_.:]+/g, '')
    .replace(/\s+/g, ' ')
    .trim();

  return cleaned.length >= 2 ? cleaned : raw.trim();
}

function extractYear(raw: string): string | null {
  const match = /\b(19\d{2}|20\d{2})\b/.exec(raw);
  return match ? match[1] : null;
}

function extractTechnicalBadges(raw: string, extension: string): string[] {
  const badges: string[] = [];

  if (/\b(2160p|4k|uhd)\b/i.test(raw)) {
    badges.push('4K');
  } else if (/\b1080p\b/i.test(raw)) {
    badges.push('1080p');
  } else if (/\b720p\b/i.test(raw)) {
    badges.push('720p');
  }

  if (/\bdual\b/i.test(raw)) {
    badges.push('DUAL');
  }

  if (/\b(10bit|10-bit|ma10p)\b/i.test(raw)) {
    badges.push('10-bit');
  }

  if (/\b(x265|h265|hevc)\b/i.test(raw)) {
    badges.push('HEVC');
  } else if (/\b(x264|h264)\b/i.test(raw)) {
    badges.push('H.264');
  }

  if (badges.length === 0 && extension) {
    badges.push(extension.toUpperCase());
  }

  return badges.slice(0, 3);
}

function formatFolderLabel(folder: string): string {
  const segments = folder
    .split('/')
    .map((segment) => cleanDisplayTitle(segment))
    .filter(Boolean);
  if (segments.length === 0) {
    return 'Biblioteca';
  }
  return segments.join(' / ');
}

function pickToneClass(seed: string): string {
  let hash = 0;
  for (let i = 0; i < seed.length; i++) {
    hash = (hash * 31 + seed.charCodeAt(i)) >>> 0;
  }
  return TONE_CLASSES[hash % TONE_CLASSES.length];
}
