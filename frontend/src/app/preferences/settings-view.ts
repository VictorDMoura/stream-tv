import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { MediaCardView, toMediaCardView } from '../media/catalog-helpers';
import { MediaItem } from '../media/media.models';
import { MediaService } from '../media/media.service';
import {
  AUDIO_LANGUAGE_OPTIONS,
  DEFAULT_SUBTITLE_VERTICAL_POSITION,
  DEFAULT_USER_PREFERENCES,
  MAX_SUBTITLE_VERTICAL_POSITION,
  MIN_SUBTITLE_VERTICAL_POSITION,
  PreferredAudioLanguage,
  PreferredSubtitleLanguage,
  SUBTITLE_BG_OPTIONS,
  SUBTITLE_COLOR_OPTIONS,
  SUBTITLE_LANGUAGE_OPTIONS,
  SUBTITLE_SIZE_OPTIONS,
  SubtitleBackground,
  SubtitleColor,
  SubtitleSize,
} from './user-preferences.models';
import { UserStateService } from './user-state.service';

export type SettingsSubmenu = 'subtitles' | 'audio';

@Component({
  selector: 'app-settings-view',
  templateUrl: './settings-view.html',
  styleUrl: './settings-view.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SettingsView {
  private readonly userStateService = inject(UserStateService);
  private readonly mediaService = inject(MediaService);

  readonly items = input<MediaItem[]>([]);

  protected readonly colorOptions = SUBTITLE_COLOR_OPTIONS;
  protected readonly sizeOptions = SUBTITLE_SIZE_OPTIONS;
  protected readonly bgOptions = SUBTITLE_BG_OPTIONS;
  protected readonly audioOptions = AUDIO_LANGUAGE_OPTIONS;
  protected readonly subtitleLangOptions = SUBTITLE_LANGUAGE_OPTIONS;
  protected readonly minVerticalPosition = MIN_SUBTITLE_VERTICAL_POSITION;
  protected readonly maxVerticalPosition = MAX_SUBTITLE_VERTICAL_POSITION;
  protected readonly defaultVerticalPosition = DEFAULT_SUBTITLE_VERTICAL_POSITION;

  protected readonly preferences = this.userStateService.preferences;
  protected readonly saveStatus = this.userStateService.saveStatus;
  protected readonly activeSubmenu = signal<SettingsSubmenu>('subtitles');

  private readonly sampleIndex = signal(0);
  private readonly failedPreviewIds = signal<Record<string, true>>({});

  protected readonly sampleCards = computed<MediaCardView[]>(() =>
    this.items().map((item) => toMediaCardView(item)),
  );

  protected readonly currentSample = computed<MediaCardView | null>(() => {
    const list = this.sampleCards();
    if (list.length === 0) {
      return null;
    }
    return list[this.sampleIndex() % list.length];
  });

  protected readonly previewImageUrl = computed<string | null>(() => {
    const sample = this.currentSample();
    if (!sample || this.failedPreviewIds()[sample.item.id]) {
      return null;
    }
    return this.mediaService.getPreviewFrameUrl(sample.item.id);
  });

  protected readonly subtitleSampleClass = computed(() => {
    const prefs = this.preferences();
    return [
      'subtitle-sample-line',
      `cue-color-${prefs.subtitleColor}`,
      `cue-size-${prefs.subtitleSize}`,
      `cue-bg-${prefs.subtitleBackground}`,
    ].join(' ');
  });

  protected readonly saveStatusLabel = computed(() => {
    switch (this.saveStatus()) {
      case 'saving':
        return 'Salvando preferências...';
      case 'saved':
        return '✓ Preferências salvas em disco';
      case 'error':
        return 'Não foi possível salvar no servidor';
      default:
        return 'Alterações salvas automaticamente no servidor';
    }
  });

  protected selectSubmenu(submenu: SettingsSubmenu): void {
    this.activeSubmenu.set(submenu);
  }

  protected setSubtitleColor(subtitleColor: SubtitleColor): void {
    this.userStateService.updatePreferences({ subtitleColor });
  }

  protected setSubtitleSize(subtitleSize: SubtitleSize): void {
    this.userStateService.updatePreferences({ subtitleSize });
  }

  protected setSubtitleBackground(subtitleBackground: SubtitleBackground): void {
    this.userStateService.updatePreferences({ subtitleBackground });
  }

  protected onSubtitleHeightInput(event: Event): void {
    const value = Number((event.target as HTMLInputElement).value);
    this.userStateService.previewPreferences({ subtitleVerticalPosition: value });
  }

  protected onSubtitleHeightCommit(event: Event): void {
    const value = Number((event.target as HTMLInputElement).value);
    this.userStateService.updatePreferences({ subtitleVerticalPosition: value });
  }

  protected resetSubtitleHeight(): void {
    this.userStateService.updatePreferences({
      subtitleVerticalPosition: DEFAULT_SUBTITLE_VERTICAL_POSITION,
    });
  }

  protected setPreferredAudio(preferredAudioLanguage: PreferredAudioLanguage): void {
    this.userStateService.updatePreferences({ preferredAudioLanguage });
  }

  protected setPreferredSubtitle(preferredSubtitleLanguage: PreferredSubtitleLanguage): void {
    this.userStateService.updatePreferences({ preferredSubtitleLanguage });
  }

  protected resetDefaults(): void {
    this.userStateService.updatePreferences({ ...DEFAULT_USER_PREFERENCES });
  }

  protected cycleSampleMovie(): void {
    const count = this.sampleCards().length;
    if (count > 1) {
      this.sampleIndex.update((index) => (index + 1) % count);
    }
  }

  protected onPreviewError(mediaId: string): void {
    this.failedPreviewIds.update((current) => ({ ...current, [mediaId]: true }));
  }
}
