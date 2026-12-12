import { buildFolderCollections, filterMediaCards, toMediaCardView } from './catalog-helpers';
import { MediaItem } from './media.models';

describe('catalog-helpers', () => {
  const sampleItems: MediaItem[] = [
    {
      id: 'm1',
      title: 'Resident Evil 2026 WEB-DL 1080p x264 DUAL 5 1-STARCKFILMES',
      fileName: 'Resident.Evil.2026.WEB-DL.1080p.x264.DUAL.mkv',
      folder: '',
      contentType: 'video/x-matroska',
      sizeBytes: 2_000_000_000,
      extension: 'mkv',
      lastModified: '2026-12-12T10:00:00Z',
    },
    {
      id: 'ep10',
      title: '[WF] Kusuriya no Hitorigoto - 10 [BD Ma10p 1080p x265 OPUS AAC][DUAL]',
      fileName: 'Kusuriya_10.mkv',
      folder: 'Animes/Kusuriya',
      contentType: 'video/x-matroska',
      sizeBytes: 500_000_000,
      extension: 'mkv',
      lastModified: '2026-12-12T10:00:00Z',
    },
    {
      id: 'ep2',
      title: '[WF] Kusuriya no Hitorigoto - 02 [BD Ma10p 1080p x265 OPUS AAC][DUAL]',
      fileName: 'Kusuriya_02.mkv',
      folder: 'Animes/Kusuriya',
      contentType: 'video/x-matroska',
      sizeBytes: 450_000_000,
      extension: 'mkv',
      lastModified: '2026-12-12T10:00:00Z',
    },
  ];

  it('extracts clean display title, year, and technical badges', () => {
    const movie = toMediaCardView(sampleItems[0]);
    expect(movie.displayTitle).toBe('Resident Evil');
    expect(movie.year).toBe('2026');
    expect(movie.badges).toContain('1080p');
    expect(movie.badges).toContain('DUAL');

    const anime = toMediaCardView(sampleItems[1]);
    expect(anime.displayTitle).toBe('Kusuriya no Hitorigoto - 10');
    expect(anime.folderLabel).toBe('Animes / Kusuriya');
    expect(anime.badges).toContain('1080p');
    expect(anime.badges).toContain('DUAL');
  });

  it('groups items by folder and sorts episodes naturally', () => {
    const cards = sampleItems.map((item) => toMediaCardView(item));
    const folders = buildFolderCollections(cards);

    expect(folders).toHaveLength(2);
    expect(folders[0].key).toBe('Animes/Kusuriya');
    expect(folders[0].itemCount).toBe(2);
    expect(folders[0].items.map((c) => c.item.id)).toEqual(['ep2', 'ep10']);

    expect(folders[1].key).toBe('');
    expect(folders[1].name).toBe('Raiz da biblioteca');
  });

  it('cleans release noise from nested folder labels while keeping raw folder searchable', () => {
    const noisyItem: MediaItem = {
      ...sampleItems[1],
      folder: '[WF] Kusuriya no Hitorigoto [BD 1080p x265 OPUS][DUAL]/Season 01',
    };
    const card = toMediaCardView(noisyItem);
    expect(card.folderLabel).toBe('Kusuriya no Hitorigoto / Season 01');
    expect(filterMediaCards([card], 'opus')).toHaveLength(1);
  });

  it('filters cards across display title, folder name, and badges', () => {
    const cards = sampleItems.map((item) => toMediaCardView(item));

    expect(filterMediaCards(cards, 'animes 02').map((c) => c.item.id)).toEqual(['ep2']);
    expect(filterMediaCards(cards, 'resident 2026').map((c) => c.item.id)).toEqual(['m1']);
    expect(filterMediaCards(cards, 'inexistente')).toEqual([]);
  });
});
