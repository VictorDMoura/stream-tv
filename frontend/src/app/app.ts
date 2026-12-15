import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Subscription } from 'rxjs';
import {
  FolderCollection,
  MediaCardView,
  buildFolderCollections,
  filterMediaCards,
  toMediaCardView,
} from './media/catalog-helpers';
import { FileSizePipe } from './media/file-size.pipe';
import { MediaCard } from './media/media-card';
import { MediaItem } from './media/media.models';
import { MediaService } from './media/media.service';
import { CinemaPlayer } from './player/cinema-player';
import { isBackKey } from './player/remote-keys';
import { formatPlaybackTimestamp } from './player/seek-accelerator';
import { SettingsView } from './preferences/settings-view';
import { UserStateService } from './preferences/user-state.service';

export type CatalogSection = 'home' | 'folders' | 'all' | 'search' | 'settings';
type ArrowDirection = 'ArrowUp' | 'ArrowDown' | 'ArrowLeft' | 'ArrowRight';

export interface ContinueWatchingEntry {
  card: MediaCardView;
  progressPercent: number;
  resumeLabel: string;
  updatedAt: string;
}

interface StreamTvHistoryState {
  streamTv: true;
  view: 'catalog' | 'player';
  section: CatalogSection;
  folderKey: string | null;
  mediaId: string | null;
}

@Component({
  selector: 'app-root',
  imports: [CinemaPlayer, FileSizePipe, MediaCard, SettingsView],
  styleUrl: './app.scss',
  templateUrl: './app.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(window:keydown)': 'handleCatalogKey($event)',
    '(window:popstate)': 'handlePopState($event)',
  },
})
export class App implements OnInit {
  private readonly mediaService = inject(MediaService);
  private readonly userStateService = inject(UserStateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');
  private pendingBackSync = false;
  private catalogSub: Subscription | null = null;

  protected readonly items = signal<MediaItem[]>([]);
  protected readonly loading = signal(false);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly selectedItem = signal<MediaItem | null>(null);

  protected readonly activeSection = signal<CatalogSection>('home');
  protected readonly activeFolderKey = signal<string | null>(null);
  protected readonly searchQuery = signal('');
  protected readonly spotlightId = signal<string | null>(null);

  protected readonly cards = computed<MediaCardView[]>(() =>
    this.items().map((item) => toMediaCardView(item)),
  );

  protected readonly folderCollections = computed<FolderCollection[]>(() =>
    buildFolderCollections(this.cards()),
  );

  protected readonly namedFolders = computed<FolderCollection[]>(() =>
    this.folderCollections().filter((group) => group.key !== ''),
  );

  protected readonly seriesCollections = computed<FolderCollection[]>(() =>
    this.namedFolders().filter((group) => group.itemCount >= 2),
  );

  protected readonly homeStandaloneCards = computed<MediaCardView[]>(() => {
    const seriesKeys = new Set(this.seriesCollections().map((g) => g.key));
    const standalone = this.cards().filter((card) => !seriesKeys.has(card.item.folder));
    return standalone.length > 0 ? standalone : this.cards().slice(0, 12);
  });

  protected readonly activeFolder = computed<FolderCollection | null>(() => {
    const key = this.activeFolderKey();
    if (key === null) {
      return null;
    }
    return this.folderCollections().find((group) => group.key === key) ?? null;
  });

  protected readonly searchResults = computed<MediaCardView[]>(() =>
    filterMediaCards(this.cards(), this.searchQuery()),
  );

  protected readonly spotlightCard = computed<MediaCardView | null>(() => {
    const allCards = this.cards();
    if (allCards.length === 0) {
      return null;
    }
    const pinnedId = this.spotlightId();
    if (pinnedId) {
      const matched = allCards.find((card) => card.item.id === pinnedId);
      if (matched) {
        return matched;
      }
    }
    const standalone = this.homeStandaloneCards();
    return standalone[0] ?? allCards[0];
  });

  protected readonly continueWatchingCards = computed<ContinueWatchingEntry[]>(() => {
    const progressMap = this.userStateService.progressById();
    const entries: ContinueWatchingEntry[] = [];
    for (const card of this.cards()) {
      const progress = progressMap[card.item.id];
      if (!progress || progress.completed || progress.positionSeconds < 10) {
        continue;
      }
      const percent =
        progress.durationSeconds > 0
          ? Math.min(
              100,
              Math.max(2, Math.round((progress.positionSeconds / progress.durationSeconds) * 100)),
            )
          : 15;
      entries.push({
        card,
        progressPercent: percent,
        resumeLabel: `Retomar de ${formatPlaybackTimestamp(progress.positionSeconds)}`,
        updatedAt: progress.updatedAt,
      });
    }
    return entries.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  });

  protected readonly spotlightResumeLabel = computed<string | null>(() => {
    const hero = this.spotlightCard();
    if (!hero) {
      return null;
    }
    const progress = this.userStateService.progressById()[hero.item.id];
    if (!progress || progress.completed || progress.positionSeconds < 10) {
      return null;
    }
    return `Continuar de ${formatPlaybackTimestamp(progress.positionSeconds)}`;
  });

  protected readonly progressPercentById = computed<Record<string, number>>(() => {
    const progressMap = this.userStateService.progressById();
    const percents: Record<string, number> = {};
    for (const [mediaId, progress] of Object.entries(progressMap)) {
      if (!progress || progress.completed || progress.positionSeconds < 10) {
        continue;
      }
      percents[mediaId] =
        progress.durationSeconds > 0
          ? Math.min(
              100,
              Math.max(2, Math.round((progress.positionSeconds / progress.durationSeconds) * 100)),
            )
          : 15;
    }
    return percents;
  });

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.catalogSub?.unsubscribe();
      this.catalogSub = null;
    });
    this.replaceHistoryState({
      streamTv: true,
      view: 'catalog',
      section: 'home',
      folderKey: null,
      mediaId: null,
    });
    this.userStateService.loadAll();
    this.loadCatalog();
  }

  protected loadCatalog(forceRefresh = false): void {
    this.catalogSub?.unsubscribe();
    this.loading.set(true);
    this.errorMessage.set(null);

    this.catalogSub = this.mediaService.listMedia(forceRefresh).subscribe({
      next: (media) => {
        this.items.set(media);
        this.loading.set(false);
      },
      error: () => {
        this.errorMessage.set('Não foi possível conectar ao servidor de mídia.');
        this.loading.set(false);
      },
    });
  }

  protected selectSection(section: CatalogSection): void {
    const changed = this.activeSection() !== section || this.activeFolderKey() !== null;
    this.activeSection.set(section);
    if (section !== 'folders') {
      this.activeFolderKey.set(null);
    }
    if (changed) {
      this.pushHistoryState({
        streamTv: true,
        view: 'catalog',
        section,
        folderKey: null,
        mediaId: null,
      });
    }
    if (section === 'search') {
      queueMicrotask(() => {
        this.searchInput()?.nativeElement.focus();
      });
    }
  }

  protected openFolder(folderKey: string): void {
    this.activeSection.set('folders');
    this.activeFolderKey.set(folderKey);
    this.pushHistoryState({
      streamTv: true,
      view: 'catalog',
      section: 'folders',
      folderKey,
      mediaId: null,
    });
  }

  protected closeFolder(): void {
    this.activeFolderKey.set(null);
    this.replaceHistoryState({
      streamTv: true,
      view: 'catalog',
      section: 'folders',
      folderKey: null,
      mediaId: null,
    });
  }

  protected onSearchInput(event: Event): void {
    const target = event.target as HTMLInputElement;
    this.searchQuery.set(target.value);
  }

  protected clearSearch(): void {
    this.searchQuery.set('');
    this.searchInput()?.nativeElement.focus();
  }

  protected previewCard(card: MediaCardView): void {
    this.spotlightId.set(card.item.id);
  }

  protected playItem(item: MediaItem): void {
    this.selectedItem.set(item);
    this.pushHistoryState({
      streamTv: true,
      view: 'player',
      section: this.activeSection(),
      folderKey: this.activeFolderKey(),
      mediaId: item.id,
    });
  }

  protected closePlayer(): void {
    this.selectedItem.set(null);
    if (typeof window !== 'undefined') {
      const current = this.readHistoryState(window.history.state);
      if (current?.view === 'player') {
        this.pendingBackSync = true;
        window.history.back();
      }
    }
  }

  protected handlePopState(event: PopStateEvent): void {
    if (this.pendingBackSync) {
      this.pendingBackSync = false;
      return;
    }

    const state = this.readHistoryState(event.state);

    if (this.selectedItem() !== null && state?.view !== 'player') {
      this.selectedItem.set(null);
      this.activeSection.set(state?.section ?? 'home');
      this.activeFolderKey.set(state?.folderKey ?? null);
      return;
    }

    if (state?.view === 'player' && state.mediaId) {
      const matched = this.items().find((item) => item.id === state.mediaId) ?? null;
      this.selectedItem.set(matched);
      if (!matched) {
        this.activeSection.set(state.section);
        this.activeFolderKey.set(state.folderKey);
      }
      return;
    }

    if (state?.view === 'catalog') {
      this.selectedItem.set(null);
      this.activeSection.set(state.section);
      this.activeFolderKey.set(state.folderKey);
      return;
    }

    this.selectedItem.set(null);
    this.activeSection.set('home');
    this.activeFolderKey.set(null);
  }

  private pushHistoryState(state: StreamTvHistoryState): void {
    if (typeof window === 'undefined') {
      return;
    }
    this.pendingBackSync = false;
    try {
      window.history.pushState(state, '');
    } catch {
      // Ignore History API restrictions in embedded webviews
    }
  }

  private replaceHistoryState(state: StreamTvHistoryState): void {
    if (typeof window === 'undefined') {
      return;
    }
    try {
      window.history.replaceState(state, '');
    } catch {
      // Ignore History API restrictions in embedded webviews
    }
  }

  private readHistoryState(raw: unknown): StreamTvHistoryState | null {
    if (typeof raw !== 'object' || raw === null) {
      return null;
    }
    const candidate = raw as Partial<StreamTvHistoryState>;
    if (candidate.streamTv !== true) {
      return null;
    }
    if (candidate.view !== 'catalog' && candidate.view !== 'player') {
      return null;
    }
    const validSections: CatalogSection[] = ['home', 'folders', 'all', 'search', 'settings'];
    const section = validSections.includes(candidate.section as CatalogSection)
      ? (candidate.section as CatalogSection)
      : 'home';
    return {
      streamTv: true,
      view: candidate.view,
      section,
      folderKey: typeof candidate.folderKey === 'string' ? candidate.folderKey : null,
      mediaId: typeof candidate.mediaId === 'string' ? candidate.mediaId : null,
    };
  }

  protected handleCatalogKey(event: KeyboardEvent): void {
    if (this.selectedItem()) {
      return;
    }

    const activeEl = document.activeElement;
    const isRangeInput = activeEl instanceof HTMLInputElement && activeEl.type === 'range';
    if (isRangeInput && (event.key === 'ArrowLeft' || event.key === 'ArrowRight')) {
      return;
    }

    const inTextInput =
      activeEl instanceof HTMLTextAreaElement ||
      (activeEl instanceof HTMLInputElement && activeEl.type !== 'range');

    if (inTextInput) {
      if (event.key === 'Escape') {
        event.preventDefault();
        if (this.searchQuery()) {
          this.searchQuery.set('');
        } else {
          activeEl.blur();
        }
      } else if (event.key === 'ArrowDown') {
        event.preventDefault();
        this.focusFirstMainItem();
      }
      return;
    }

    if (event.key === '/' && !event.ctrlKey && !event.metaKey) {
      event.preventDefault();
      this.selectSection('search');
      return;
    }

    if (isBackKey(event)) {
      if (this.activeFolderKey() !== null) {
        event.preventDefault();
        this.closeFolder();
        return;
      }
      if (this.activeSection() !== 'home') {
        event.preventDefault();
        this.selectSection('home');
        return;
      }
      return;
    }

    if (
      event.key === 'ArrowRight' ||
      event.key === 'ArrowLeft' ||
      event.key === 'ArrowDown' ||
      event.key === 'ArrowUp'
    ) {
      event.preventDefault();
      this.moveFocusSpatial(event.key);
    }
  }

  private focusFirstMainItem(): void {
    const first = document.querySelector<HTMLElement>(
      '.main-stage [data-tv-focusable="true"]:not(input)',
    );
    first?.focus();
  }

  private moveFocusSpatial(direction: ArrowDirection): void {
    const focusables = Array.from(
      document.querySelectorAll<HTMLElement>('[data-tv-focusable="true"]'),
    ).filter((el) => !el.hasAttribute('disabled'));

    if (focusables.length === 0) {
      return;
    }

    const activeEl = document.activeElement as HTMLElement | null;
    const currentIndex = activeEl ? focusables.indexOf(activeEl) : -1;
    if (currentIndex === -1) {
      focusables[0].focus();
      return;
    }

    const currentRect = focusables[currentIndex].getBoundingClientRect();
    const hasGeometry = currentRect.width > 0 && currentRect.height > 0;

    if (!hasGeometry) {
      const step = direction === 'ArrowRight' || direction === 'ArrowDown' ? 1 : -1;
      const nextIndex = (currentIndex + step + focusables.length) % focusables.length;
      focusables[nextIndex].focus();
      return;
    }

    const cx = currentRect.left + currentRect.width / 2;
    const cy = currentRect.top + currentRect.height / 2;

    let bestEl: HTMLElement | null = null;
    let bestScore = Number.POSITIVE_INFINITY;

    for (let i = 0; i < focusables.length; i++) {
      if (i === currentIndex) {
        continue;
      }
      const rect = focusables[i].getBoundingClientRect();
      if (rect.width === 0 && rect.height === 0) {
        continue;
      }
      const tx = rect.left + rect.width / 2;
      const ty = rect.top + rect.height / 2;
      const dx = tx - cx;
      const dy = ty - cy;

      let primary: number;
      let cross: number;
      if (direction === 'ArrowRight' && dx > 8) {
        primary = dx;
        cross = Math.abs(dy);
      } else if (direction === 'ArrowLeft' && dx < -8) {
        primary = -dx;
        cross = Math.abs(dy);
      } else if (direction === 'ArrowDown' && dy > 8) {
        primary = dy;
        cross = Math.abs(dx);
      } else if (direction === 'ArrowUp' && dy < -8) {
        primary = -dy;
        cross = Math.abs(dx);
      } else {
        continue;
      }

      const score = primary + cross * 2.2;
      if (score < bestScore) {
        bestScore = score;
        bestEl = focusables[i];
      }
    }

    if (bestEl) {
      bestEl.focus();
      if (typeof bestEl.scrollIntoView === 'function') {
        bestEl.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' });
      }
    }
  }
}
