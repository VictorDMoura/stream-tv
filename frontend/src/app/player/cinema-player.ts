import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterRenderEffect,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import type Hls from 'hls.js';
import { DurationPipe } from '../media/duration.pipe';
import { FileSizePipe } from '../media/file-size.pipe';
import { AudioTrack, MediaDetails, MediaItem, SubtitleTrack } from '../media/media.models';
import { MediaService } from '../media/media.service';
import {
  DEFAULT_SUBTITLE_VERTICAL_POSITION,
  MAX_SUBTITLE_VERTICAL_POSITION,
  MIN_SUBTITLE_VERTICAL_POSITION,
  SUBTITLE_BG_OPTIONS,
  SUBTITLE_COLOR_OPTIONS,
  SUBTITLE_OFFSET_STEP_MS,
  SUBTITLE_SIZE_OPTIONS,
  SubtitleBackground,
  SubtitleColor,
  SubtitleSize,
  clampSubtitleOffset,
  formatSubtitleOffset,
  matchesLanguagePreference,
} from '../preferences/user-preferences.models';
import { UserStateService } from '../preferences/user-state.service';
import { buildLowMemoryHlsConfig } from './hls-memory-config';
import {
  WEBOS_KEY_CODES,
  isBackKey,
  isBlueKey,
  isGreenKey,
  isRedKey,
  isYellowKey,
} from './remote-keys';
import {
  BASE_SEEK_STEP_SECONDS,
  computeAcceleratedStepSeconds,
  formatPlaybackTimestamp,
  formatSignedSeekDelta,
} from './seek-accelerator';
import { applyCueAdjustments } from './subtitle-cue-adjuster';

const OVERLAY_IDLE_MS = 3500;
const MANUAL_HIDE_COOLDOWN_MS = 900;
const POINTER_REVEAL_THRESHOLD_PX = 14;
const PROGRESS_SAVE_INTERVAL_MS = 10_000;
const MIN_RESUME_SECONDS = 10;
const MIN_SAVE_SECONDS = 5;
const RESUME_TOLERANCE_SECONDS = 20;
const SEEK_COMMIT_DEBOUNCE_MS = 280;
const SEEK_HUD_LINGER_MS = 950;

interface WebkitFullscreenElement extends HTMLElement {
  webkitRequestFullscreen?: () => Promise<void> | void;
}

interface WebkitVideoElement extends HTMLVideoElement {
  webkitEnterFullscreen?: () => void;
}

interface WebkitDocument extends Document {
  webkitFullscreenElement?: Element | null;
  webkitExitFullscreen?: () => Promise<void> | void;
}

@Component({
  selector: 'app-cinema-player',
  imports: [DurationPipe, FileSizePipe],
  templateUrl: './cinema-player.html',
  styleUrl: './cinema-player.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(window:keydown)': 'handleRemoteKey($event)',
    '(window:keyup)': 'handleRemoteKeyUp($event)',
    '(document:fullscreenchange)': 'syncFullscreenState()',
    '(document:webkitfullscreenchange)': 'syncFullscreenState()',
  },
})
export class CinemaPlayer {
  private readonly mediaService = inject(MediaService);
  private readonly userStateService = inject(UserStateService);
  private readonly destroyRef = inject(DestroyRef);

  readonly media = input.required<MediaItem>();
  readonly closed = output<void>();

  protected readonly playerContainer = viewChild<ElementRef<HTMLElement>>('playerContainer');
  protected readonly videoPlayer = viewChild<ElementRef<HTMLVideoElement>>('videoPlayer');

  protected readonly colorOptions = SUBTITLE_COLOR_OPTIONS;
  protected readonly sizeOptions = SUBTITLE_SIZE_OPTIONS;
  protected readonly bgOptions = SUBTITLE_BG_OPTIONS;
  protected readonly minVerticalPosition = MIN_SUBTITLE_VERTICAL_POSITION;
  protected readonly maxVerticalPosition = MAX_SUBTITLE_VERTICAL_POSITION;
  protected readonly defaultVerticalPosition = DEFAULT_SUBTITLE_VERTICAL_POSITION;
  protected readonly preferences = this.userStateService.preferences;

  protected readonly details = signal<MediaDetails | null>(null);
  protected readonly selectedAudioIndex = signal<number | null>(null);
  protected readonly selectedSubtitleId = signal<string | null>(null);
  protected readonly subtitleOffsetMs = signal(0);
  private readonly hlsStartSeconds = signal<number | null>(null);
  protected readonly isFullscreen = signal(false);
  protected readonly controlsVisible = signal(true);
  protected readonly settingsOpen = signal(false);
  protected readonly settingsSubmenu = signal<'main' | 'subtitles' | 'audio'>('main');
  protected readonly isPlaying = signal(true);
  protected readonly statusMessage = signal<string | null>('Carregando vídeo...');

  protected readonly seekHudVisible = signal(false);
  protected readonly seekDirection = signal<1 | -1>(1);
  protected readonly seekTargetSeconds = signal(0);
  protected readonly seekDurationSeconds = signal(0);
  protected readonly seekDeltaSeconds = signal(0);
  protected readonly seekStepSeconds = signal(BASE_SEEK_STEP_SECONDS);

  private hideTimer: ReturnType<typeof setTimeout> | null = null;
  private seekCommitTimer: ReturnType<typeof setTimeout> | null = null;
  private seekHudTimer: ReturnType<typeof setTimeout> | null = null;
  private subtitleToastTimer: ReturnType<typeof setTimeout> | null = null;
  private hlsInstance: Hls | null = null;
  private attachedSourceUrl: string | null = null;
  private pendingSeekSeconds: number | null = null;
  private activeResumeTargetSeconds: number | null = null;
  private attachSequence = 0;
  private isApplyingTrackMode = false;
  private listenedTextTracks: TextTrackList | null = null;
  private lastProgressSavedMs = 0;
  private lastSavedProgressKey: string | null = null;
  private hasCleanedUp = false;
  private manualHideUntilMs = 0;
  private lastPointerX: number | null = null;
  private lastPointerY: number | null = null;
  private lastCueAdjustKey: string | null = null;

  private seekHoldDirection: 1 | -1 | null = null;
  private seekHoldStartMs = 0;
  private seekOriginSeconds = 0;
  private seekPreviewSeconds = 0;
  private isHoldingSeek = false;

  private readonly onNativeTextTracksChange = (): void => {
    if (this.isApplyingTrackMode) {
      return;
    }
    const video = this.videoPlayer()?.nativeElement;
    if (!video?.textTracks) {
      return;
    }
    const activeId = this.selectedSubtitleId();
    let showingCount = 0;
    for (const track of video.textTracks) {
      if (track.mode === 'showing') {
        showingCount++;
      }
    }
    if (showingCount > 1) {
      this.applyExclusiveSubtitleMode(video, activeId);
      return;
    }
    if (activeId !== null && video.textTracks.length > 0 && showingCount === 0) {
      this.selectedSubtitleId.set(null);
    }
  };

  protected readonly videoCueClasses = computed(() => {
    const prefs = this.preferences();
    return [
      'cinema-video',
      `cue-color-${prefs.subtitleColor}`,
      `cue-size-${prefs.subtitleSize}`,
      `cue-bg-${prefs.subtitleBackground}`,
    ].join(' ');
  });

  protected readonly directStreamUrl = computed(() =>
    this.mediaService.getStreamUrl(this.media().id),
  );

  protected readonly activeHlsUrl = computed(() => {
    const audioIndex = this.selectedAudioIndex();
    if (audioIndex === null) {
      return null;
    }
    return this.mediaService.getHlsPlaylistUrl(this.media().id, audioIndex, this.hlsStartSeconds());
  });

  protected readonly audioTracks = computed<AudioTrack[]>(() => this.details()?.audioTracks ?? []);

  protected readonly activeAudioLabel = computed(() => {
    const tracks = this.audioTracks();
    const index = this.selectedAudioIndex();
    if (tracks.length === 0 || index === null) {
      return null;
    }
    const track = tracks.find((t) => t.audioIndex === index) ?? tracks[0];
    return this.formatAudioLabel(track);
  });

  protected readonly selectableSubtitles = computed<SubtitleTrack[]>(() => {
    const info = this.details();
    return info ? info.subtitles.filter((sub) => sub.textBased) : [];
  });

  protected readonly activeSubtitleTrack = computed<SubtitleTrack | null>(() => {
    const activeId = this.selectedSubtitleId();
    if (!activeId) {
      return null;
    }
    return this.selectableSubtitles().find((sub) => sub.id === activeId) ?? null;
  });

  protected readonly activeSubtitleLabel = computed(() => {
    return this.activeSubtitleTrack()?.label ?? 'Desativada';
  });

  protected readonly subtitleOffsetLabel = computed(() =>
    formatSubtitleOffset(this.subtitleOffsetMs()),
  );

  protected readonly subtitleSubmenuSummary = computed(() => {
    const base = this.activeSubtitleLabel();
    const height = this.preferences().subtitleVerticalPosition;
    return `${base} · Altura ${height}%`;
  });

  protected readonly audioSubmenuSummary = computed(() => {
    const active = this.activeAudioLabel();
    const count = this.audioTracks().length;
    if (!active) {
      return 'Padrão do vídeo';
    }
    return count > 1 ? `${active} · ${count} faixas` : `${active} · Faixa única`;
  });

  protected readonly resolutionBadge = computed(() => {
    const height = this.details()?.height;
    return height ? `${height}p` : null;
  });

  protected readonly seekDeltaLabel = computed(() =>
    formatSignedSeekDelta(this.seekDeltaSeconds()),
  );

  protected readonly seekTargetLabel = computed(() =>
    formatPlaybackTimestamp(this.seekTargetSeconds()),
  );

  protected readonly seekDurationLabel = computed(() => {
    const dur = this.seekDurationSeconds();
    return dur > 0 ? formatPlaybackTimestamp(dur) : null;
  });

  protected readonly seekProgressPercent = computed(() => {
    const dur = this.seekDurationSeconds();
    if (dur <= 0) {
      return 0;
    }
    return Math.min(100, Math.max(0, (this.seekTargetSeconds() / dur) * 100));
  });

  protected readonly seekSpeedBadge = computed(() => {
    const step = this.seekStepSeconds();
    return step > BASE_SEEK_STEP_SECONDS ? `${step}s / pulso` : null;
  });

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.cleanupPlayback();
    });

    effect((onCleanup) => {
      const mediaId = this.media().id;
      untracked(() => {
        this.hasCleanedUp = false;
        this.lastSavedProgressKey = null;
        this.activeResumeTargetSeconds = null;
        this.hlsStartSeconds.set(null);
        this.manualHideUntilMs = 0;
        this.lastPointerX = null;
        this.lastPointerY = null;
        this.subtitleOffsetMs.set(0);
        this.settingsOpen.set(false);
        this.settingsSubmenu.set('main');
        this.lastProgressSavedMs = 0;
        this.revealControls();
      });

      const sub = this.mediaService.getMediaDetails(mediaId).subscribe({
        next: (mediaDetails) => {
          this.details.set(mediaDetails);
          const prefs = untracked(() => this.userStateService.preferences());
          const saved = untracked(() => this.userStateService.getProgress(mediaId));
          const hasResume =
            saved !== null && !saved.completed && saved.positionSeconds >= MIN_RESUME_SECONDS;

          this.subtitleOffsetMs.set(clampSubtitleOffset(saved?.subtitleOffsetMs ?? 0));

          if (hasResume) {
            this.pendingSeekSeconds = saved.positionSeconds;
            this.activeResumeTargetSeconds = saved.positionSeconds;
            this.hlsStartSeconds.set(saved.positionSeconds);
            this.statusMessage.set(
              `Retomando de ${formatPlaybackTimestamp(saved.positionSeconds)}...`,
            );
          } else {
            this.activeResumeTargetSeconds = null;
            this.hlsStartSeconds.set(null);
          }

          this.selectedAudioIndex.set(
            this.pickInitialAudioIndex(
              mediaDetails.audioTracks,
              hasResume ? saved.audioIndex : null,
              prefs.preferredAudioLanguage,
            ),
          );

          const textSubs = mediaDetails.subtitles.filter((s) => s.textBased);
          this.selectedSubtitleId.set(
            this.pickInitialSubtitleId(
              textSubs,
              hasResume ? saved : null,
              prefs.preferredSubtitleLanguage,
            ),
          );
        },
        error: () => {
          this.details.set(null);
          this.selectedAudioIndex.set(0);
          this.selectedSubtitleId.set(null);
        },
      });
      onCleanup(() => sub.unsubscribe());
    });

    afterRenderEffect({
      write: () => {
        const video = this.videoPlayer()?.nativeElement;
        const hlsUrl = this.activeHlsUrl();
        if (!video || !hlsUrl || this.attachedSourceUrl === hlsUrl) {
          return;
        }
        void this.attachSource(video, hlsUrl);
      },
    });

    afterRenderEffect({
      write: () => {
        const video = this.videoPlayer()?.nativeElement;
        const activeId = this.selectedSubtitleId();
        const offsetMs = this.subtitleOffsetMs();
        const verticalPosition = this.preferences().subtitleVerticalPosition;
        this.activeSubtitleTrack();
        if (!video?.textTracks) {
          return;
        }
        this.ensureTextTracksListener(video.textTracks);
        this.applyExclusiveSubtitleMode(video, activeId);
        this.applyCueAdjustmentsToVideo(video, offsetMs, verticalPosition, true);
      },
    });
  }

  protected subtitleUrl(trackId: string): string {
    return this.mediaService.getSubtitleUrl(this.media().id, trackId);
  }

  protected formatAudioLabel(track: AudioTrack): string {
    const lang = track.language ? track.language.toUpperCase() : null;
    if (track.title && lang) {
      return `${track.title} (${lang})`;
    }
    if (track.title) {
      return track.title;
    }
    if (lang) {
      return lang;
    }
    return `Faixa ${track.audioIndex + 1}`;
  }

  protected formatAudioMeta(track: AudioTrack): string {
    const parts: string[] = [];
    if (track.codec) {
      parts.push(track.codec.toUpperCase());
    }
    if (track.channels) {
      parts.push(
        track.channels === 6 ? '5.1' : track.channels === 8 ? '7.1' : `${track.channels}.0`,
      );
    }
    return parts.join(' · ');
  }

  protected selectAudioTrack(audioIndex: number): void {
    if (this.selectedAudioIndex() === audioIndex) {
      return;
    }
    const video = this.videoPlayer()?.nativeElement;
    if (video && Number.isFinite(video.currentTime) && video.currentTime > 1) {
      this.pendingSeekSeconds = video.currentTime;
      this.activeResumeTargetSeconds = video.currentTime;
      this.hlsStartSeconds.set(video.currentTime);
    }
    const target = this.audioTracks().find((t) => t.audioIndex === audioIndex);
    if (target) {
      this.statusMessage.set(`Trocando áudio para ${this.formatAudioLabel(target)}...`);
    }
    this.selectedAudioIndex.set(audioIndex);
    this.persistCurrentProgress(true);
    this.revealControls();
  }

  protected cycleAudioTrack(): void {
    const tracks = this.audioTracks();
    if (tracks.length <= 1) {
      return;
    }
    const currentIndex = this.selectedAudioIndex() ?? tracks[0].audioIndex;
    const pos = tracks.findIndex((t) => t.audioIndex === currentIndex);
    const next = tracks[(pos + 1) % tracks.length];
    this.selectAudioTrack(next.audioIndex);
  }

  protected selectSubtitle(trackId: string | null): void {
    this.selectedSubtitleId.set(trackId);
    this.persistCurrentProgress(true);
    this.revealControls();
  }

  protected cycleSubtitle(): void {
    const tracks = this.selectableSubtitles();
    if (tracks.length === 0) {
      return;
    }
    const currentId = this.selectedSubtitleId();
    if (!currentId) {
      this.selectSubtitle(tracks[0].id);
    } else {
      const currentIndex = tracks.findIndex((t) => t.id === currentId);
      const nextTrack = tracks[currentIndex + 1];
      this.selectSubtitle(nextTrack ? nextTrack.id : null);
    }
  }

  protected toggleSettings(): void {
    const next = !this.settingsOpen();
    this.settingsOpen.set(next);
    this.settingsSubmenu.set('main');
    if (next) {
      this.clearHideTimer();
      this.controlsVisible.set(true);
      this.focusFirstDrawerControl();
    } else {
      this.revealControls();
    }
  }

  protected openSettingsSubmenu(submenu: 'main' | 'subtitles' | 'audio'): void {
    this.settingsSubmenu.set(submenu);
    this.focusFirstDrawerControl();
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

  protected adjustSubtitleOffset(deltaMs: number): void {
    const next = clampSubtitleOffset(this.subtitleOffsetMs() + deltaMs);
    this.subtitleOffsetMs.set(next);
    this.flashSubtitleStatus(`Legenda: ${formatSubtitleOffset(next)}`);
    this.persistCurrentProgress(true);
  }

  protected resetSubtitleOffset(): void {
    this.subtitleOffsetMs.set(0);
    this.flashSubtitleStatus(`Legenda: ${formatSubtitleOffset(0)}`);
    this.persistCurrentProgress(true);
  }

  protected onTrackLoaded(): void {
    const video = this.videoPlayer()?.nativeElement;
    if (!video?.textTracks) {
      return;
    }
    this.applyExclusiveSubtitleMode(video, this.selectedSubtitleId());
    this.applyCueAdjustmentsToVideo(
      video,
      this.subtitleOffsetMs(),
      this.preferences().subtitleVerticalPosition,
      true,
    );
  }

  private focusFirstDrawerControl(): void {
    queueMicrotask(() => {
      const firstControl = this.playerContainer()?.nativeElement.querySelector<HTMLElement>(
        '.settings-drawer [data-tv-focusable="true"]',
      );
      firstControl?.focus();
    });
  }

  protected restartFromBeginning(): void {
    const video = this.videoPlayer()?.nativeElement;
    if (video) {
      video.currentTime = 0;
    }
    this.activeResumeTargetSeconds = null;
    this.lastSavedProgressKey = null;
    this.userStateService.clearProgress(this.media().id);
    this.settingsOpen.set(false);
    this.statusMessage.set('Recomeçando do início...');
    this.revealControls();
  }

  protected toggleFullscreen(): void {
    this.settingsOpen.set(false);
    this.revealControls();
    const doc = document as WebkitDocument;
    const activeFullscreen = doc.fullscreenElement ?? doc.webkitFullscreenElement;

    if (activeFullscreen) {
      this.exitFullscreen();
      return;
    }

    const container = this.playerContainer()?.nativeElement as WebkitFullscreenElement | undefined;
    const video = this.videoPlayer()?.nativeElement as WebkitVideoElement | undefined;

    if (container?.requestFullscreen) {
      void Promise.resolve(container.requestFullscreen()).catch(() => {
        if (video?.requestFullscreen) {
          void Promise.resolve(video.requestFullscreen()).catch(() => {
            video.webkitEnterFullscreen?.();
          });
        } else {
          video?.webkitEnterFullscreen?.();
        }
      });
    } else if (container?.webkitRequestFullscreen) {
      void Promise.resolve(container.webkitRequestFullscreen());
    } else if (video?.webkitEnterFullscreen) {
      video.webkitEnterFullscreen();
    }
  }

  protected toggleControls(): void {
    if (this.controlsVisible()) {
      this.settingsOpen.set(false);
      this.clearHideTimer();
      this.manualHideUntilMs = Date.now() + MANUAL_HIDE_COOLDOWN_MS;
      this.lastPointerX = null;
      this.lastPointerY = null;
      this.controlsVisible.set(false);
      const active = document.activeElement as HTMLElement | null;
      if (active && this.playerContainer()?.nativeElement.contains(active)) {
        active.blur();
      }
    } else {
      this.manualHideUntilMs = 0;
      this.revealControls();
    }
  }

  protected onPointerMove(event: PointerEvent): void {
    if (event.pointerType === 'touch') {
      return;
    }
    const now = Date.now();
    if (!this.controlsVisible()) {
      if (now < this.manualHideUntilMs) {
        this.lastPointerX = event.clientX;
        this.lastPointerY = event.clientY;
        return;
      }
      if (
        this.lastPointerX !== null &&
        this.lastPointerY !== null &&
        Math.hypot(event.clientX - this.lastPointerX, event.clientY - this.lastPointerY) <
          POINTER_REVEAL_THRESHOLD_PX
      ) {
        return;
      }
    }
    this.lastPointerX = event.clientX;
    this.lastPointerY = event.clientY;
    this.revealControls();
  }

  protected onContainerPointerDown(event: PointerEvent): void {
    if (this.controlsVisible() || Date.now() < this.manualHideUntilMs) {
      return;
    }
    const target = event.target as HTMLElement | null;
    if (target?.closest('.overlay-bar, .settings-drawer')) {
      return;
    }
    this.revealControls();
  }

  protected blockContextMenu(event: Event): void {
    event.preventDefault();
  }

  protected closePlayer(): void {
    this.cleanupPlayback();
    this.closed.emit();
  }

  private cleanupPlayback(): void {
    if (this.hasCleanedUp) {
      return;
    }
    this.hasCleanedUp = true;
    this.persistCurrentProgress(true);
    this.clearHideTimer();
    this.clearSeekTimers();
    this.clearSubtitleToastTimer();
    this.exitFullscreen();
    this.destroyHls();
    this.detachTextTracksListener();
    this.lastCueAdjustKey = null;
    this.releaseVideoElement(this.videoPlayer()?.nativeElement);
    this.details.set(null);
  }

  protected revealControls(): void {
    this.controlsVisible.set(true);
    this.scheduleAutoHide();
  }

  protected onLoadedMetadata(): void {
    const video = this.videoPlayer()?.nativeElement;
    if (video?.textTracks) {
      this.applyExclusiveSubtitleMode(video, this.selectedSubtitleId());
    }
  }

  protected onCanPlay(): void {
    const video = this.videoPlayer()?.nativeElement;
    if (video?.textTracks) {
      this.applyExclusiveSubtitleMode(video, this.selectedSubtitleId());
    }
    if (
      this.activeResumeTargetSeconds === null ||
      (video &&
        Math.abs(video.currentTime - this.activeResumeTargetSeconds) <= RESUME_TOLERANCE_SECONDS)
    ) {
      this.activeResumeTargetSeconds = null;
      this.statusMessage.set(null);
    }
  }

  protected onPlay(): void {
    this.isPlaying.set(true);
    this.statusMessage.set(null);
    this.scheduleAutoHide();
  }

  protected onPause(): void {
    this.isPlaying.set(false);
    this.clearHideTimer();
    this.controlsVisible.set(true);
    this.persistCurrentProgress(true);
  }

  protected onTimeUpdate(): void {
    this.persistCurrentProgress(false);
  }

  protected syncFullscreenState(): void {
    const doc = document as WebkitDocument;
    this.isFullscreen.set(Boolean(doc.fullscreenElement ?? doc.webkitFullscreenElement));
  }

  protected handleRemoteKey(event: KeyboardEvent): void {
    if (isRedKey(event)) {
      event.preventDefault();
      this.toggleControls();
      return;
    }

    this.revealControls();

    if (isBackKey(event)) {
      event.preventDefault();
      if (this.settingsOpen()) {
        if (this.settingsSubmenu() !== 'main') {
          this.openSettingsSubmenu('main');
          return;
        }
        this.settingsOpen.set(false);
        this.revealControls();
        return;
      }
      this.closePlayer();
      return;
    }

    if (event.key === 's' || event.key === 'S') {
      event.preventDefault();
      this.toggleSettings();
      return;
    }

    if (event.key === 'a' || event.key === 'A' || isGreenKey(event)) {
      event.preventDefault();
      this.cycleAudioTrack();
      return;
    }

    if (event.key === 'f' || event.key === 'F' || isBlueKey(event)) {
      event.preventDefault();
      this.toggleFullscreen();
      return;
    }

    if (event.key === 'c' || event.key === 'C' || isYellowKey(event)) {
      event.preventDefault();
      this.cycleSubtitle();
      return;
    }

    if (event.key === 'g' || event.key === 'G') {
      event.preventDefault();
      this.adjustSubtitleOffset(-SUBTITLE_OFFSET_STEP_MS);
      return;
    }

    if (event.key === 'h' || event.key === 'H') {
      event.preventDefault();
      this.adjustSubtitleOffset(SUBTITLE_OFFSET_STEP_MS);
      return;
    }

    if (this.settingsOpen()) {
      const activeEl = document.activeElement;
      const onRangeSlider = activeEl instanceof HTMLInputElement && activeEl.type === 'range';
      if (onRangeSlider && (event.key === 'ArrowLeft' || event.key === 'ArrowRight')) {
        return;
      }
      if (
        event.key === 'ArrowUp' ||
        event.key === 'ArrowDown' ||
        event.key === 'ArrowLeft' ||
        event.key === 'ArrowRight'
      ) {
        event.preventDefault();
        this.moveFocusInsideDrawer(event.key);
      }
      return;
    }

    const video = this.videoPlayer()?.nativeElement;
    if (!video) {
      return;
    }

    if (event.keyCode === WEBOS_KEY_CODES.PLAY && typeof video.play === 'function') {
      event.preventDefault();
      void Promise.resolve(video.play()).catch(() => undefined);
    } else if (event.keyCode === WEBOS_KEY_CODES.PAUSE && typeof video.pause === 'function') {
      event.preventDefault();
      video.pause();
    } else if (event.key === 'ArrowRight' || event.keyCode === WEBOS_KEY_CODES.FAST_FORWARD) {
      event.preventDefault();
      this.handleSeekKeyDown(video, 1, event.repeat);
    } else if (event.key === 'ArrowLeft' || event.keyCode === WEBOS_KEY_CODES.REWIND) {
      event.preventDefault();
      this.handleSeekKeyDown(video, -1, event.repeat);
    }
  }

  protected handleRemoteKeyUp(event: KeyboardEvent): void {
    const isRight = event.key === 'ArrowRight' || event.keyCode === WEBOS_KEY_CODES.FAST_FORWARD;
    const isLeft = event.key === 'ArrowLeft' || event.keyCode === WEBOS_KEY_CODES.REWIND;
    if (!isRight && !isLeft) {
      return;
    }

    if (this.isHoldingSeek) {
      this.commitAcceleratedSeek();
    }
    this.seekHoldDirection = null;
  }

  private handleSeekKeyDown(video: HTMLVideoElement, direction: 1 | -1, isRepeat: boolean): void {
    this.activeResumeTargetSeconds = null;
    const duration = this.resolveDurationSeconds(video);
    const maxTime = duration > 0 ? duration : Number.POSITIVE_INFINITY;
    const now = Date.now();

    if (!isRepeat || this.seekHoldDirection !== direction) {
      if (this.isHoldingSeek) {
        this.commitAcceleratedSeek();
      }
      const origin = Number.isFinite(video.currentTime) ? video.currentTime : 0;
      const target = Math.min(maxTime, Math.max(0, origin + direction * BASE_SEEK_STEP_SECONDS));
      video.currentTime = target;

      this.seekHoldDirection = direction;
      this.seekHoldStartMs = now;
      this.seekOriginSeconds = origin;
      this.seekPreviewSeconds = target;
      this.isHoldingSeek = false;

      this.updateSeekHud(direction, target, duration, target - origin, BASE_SEEK_STEP_SECONDS);
      this.scheduleSeekHudHide();
      return;
    }

    this.isHoldingSeek = true;
    const step = computeAcceleratedStepSeconds(now - this.seekHoldStartMs);
    const target = Math.min(maxTime, Math.max(0, this.seekPreviewSeconds + direction * step));
    this.seekPreviewSeconds = target;

    this.updateSeekHud(direction, target, duration, target - this.seekOriginSeconds, step);
    this.clearSeekHudTimer();
    this.clearSeekCommitTimer();
    this.seekCommitTimer = setTimeout(() => {
      this.commitAcceleratedSeek();
      this.seekHoldDirection = null;
    }, SEEK_COMMIT_DEBOUNCE_MS);
  }

  private commitAcceleratedSeek(): void {
    this.clearSeekCommitTimer();
    if (!this.isHoldingSeek) {
      return;
    }
    this.isHoldingSeek = false;
    const video = this.videoPlayer()?.nativeElement;
    if (video) {
      video.currentTime = this.seekPreviewSeconds;
      this.persistCurrentProgress(true);
    }
    this.scheduleSeekHudHide();
  }

  private updateSeekHud(
    direction: 1 | -1,
    targetSeconds: number,
    durationSeconds: number,
    deltaSeconds: number,
    stepSeconds: number,
  ): void {
    this.seekDirection.set(direction);
    this.seekTargetSeconds.set(targetSeconds);
    this.seekDurationSeconds.set(durationSeconds);
    this.seekDeltaSeconds.set(deltaSeconds);
    this.seekStepSeconds.set(stepSeconds);
    this.seekHudVisible.set(true);
  }

  private scheduleSeekHudHide(): void {
    this.clearSeekHudTimer();
    this.seekHudTimer = setTimeout(() => {
      this.seekHudVisible.set(false);
    }, SEEK_HUD_LINGER_MS);
  }

  private clearSeekCommitTimer(): void {
    if (this.seekCommitTimer !== null) {
      clearTimeout(this.seekCommitTimer);
      this.seekCommitTimer = null;
    }
  }

  private clearSeekHudTimer(): void {
    if (this.seekHudTimer !== null) {
      clearTimeout(this.seekHudTimer);
      this.seekHudTimer = null;
    }
  }

  private clearSeekTimers(): void {
    this.clearSeekCommitTimer();
    this.clearSeekHudTimer();
  }

  private moveFocusInsideDrawer(direction: string): void {
    const container = this.playerContainer()?.nativeElement;
    if (!container) {
      return;
    }
    const focusables = Array.from(
      container.querySelectorAll<HTMLElement>('.settings-drawer [data-tv-focusable="true"]'),
    );
    if (focusables.length === 0) {
      return;
    }
    const active = document.activeElement as HTMLElement | null;
    const index = active ? focusables.indexOf(active) : -1;
    const step = direction === 'ArrowRight' || direction === 'ArrowDown' ? 1 : -1;
    const nextIndex = index === -1 ? 0 : (index + step + focusables.length) % focusables.length;
    focusables[nextIndex].focus();
  }

  private pickInitialAudioIndex(
    tracks: AudioTrack[],
    savedAudioIndex: number | null,
    preferredLanguage: string,
  ): number {
    if (tracks.length === 0) {
      return 0;
    }
    if (savedAudioIndex !== null && tracks.some((t) => t.audioIndex === savedAudioIndex)) {
      return savedAudioIndex;
    }
    if (preferredLanguage !== 'auto') {
      const matched = tracks.find((t) =>
        matchesLanguagePreference(t.language, t.title, preferredLanguage),
      );
      if (matched) {
        return matched.audioIndex;
      }
    }
    const defaultTrack = tracks.find((t) => t.defaultTrack) ?? tracks[0];
    return defaultTrack.audioIndex;
  }

  private pickInitialSubtitleId(
    textSubs: SubtitleTrack[],
    savedProgress: { subtitleId: string | null } | null,
    preferredLanguage: string,
  ): string | null {
    if (textSubs.length === 0) {
      return null;
    }
    if (savedProgress !== null) {
      if (savedProgress.subtitleId === null) {
        return null;
      }
      if (textSubs.some((s) => s.id === savedProgress.subtitleId)) {
        return savedProgress.subtitleId;
      }
    }
    if (preferredLanguage === 'off') {
      return null;
    }
    if (preferredLanguage !== 'auto') {
      const matched = textSubs.find((s) =>
        matchesLanguagePreference(s.language, s.label, preferredLanguage),
      );
      if (matched) {
        return matched.id;
      }
    }
    return textSubs.find((s) => s.defaultTrack)?.id ?? null;
  }

  private resolveDurationSeconds(video: HTMLVideoElement): number {
    if (Number.isFinite(video.duration) && video.duration > 0) {
      return video.duration;
    }
    return this.details()?.durationSeconds ?? 0;
  }

  private persistCurrentProgress(force: boolean): void {
    const video = this.videoPlayer()?.nativeElement;
    if (!video || !Number.isFinite(video.currentTime) || video.currentTime < MIN_SAVE_SECONDS) {
      return;
    }
    if (this.activeResumeTargetSeconds !== null) {
      if (
        Math.abs(video.currentTime - this.activeResumeTargetSeconds) <= RESUME_TOLERANCE_SECONDS
      ) {
        this.activeResumeTargetSeconds = null;
      } else {
        return;
      }
    }
    const now = Date.now();
    if (!force && now - this.lastProgressSavedMs < PROGRESS_SAVE_INTERVAL_MS) {
      return;
    }
    const positionSeconds = Math.floor(video.currentTime);
    const durationSeconds = Math.floor(this.resolveDurationSeconds(video));
    const audioIndex = this.selectedAudioIndex();
    const subtitleId = this.selectedSubtitleId();
    const subtitleOffsetMs = this.subtitleOffsetMs();
    const mediaId = this.media().id;
    const key = `${mediaId}:${positionSeconds}:${audioIndex ?? ''}:${subtitleId ?? ''}:${subtitleOffsetMs}`;
    if (key === this.lastSavedProgressKey) {
      return;
    }

    this.lastProgressSavedMs = now;
    this.lastSavedProgressKey = key;
    this.userStateService.saveProgress(mediaId, {
      positionSeconds,
      durationSeconds,
      audioIndex,
      subtitleId,
      subtitleOffsetMs,
    });
  }

  private async attachSource(video: HTMLVideoElement, hlsUrl: string): Promise<void> {
    const hadPreviousSource = this.attachedSourceUrl !== null;
    this.destroyHls();
    if (hadPreviousSource) {
      this.releaseVideoElement(video);
    }
    this.attachedSourceUrl = hlsUrl;
    const sequence = ++this.attachSequence;
    const seekTarget = this.pendingSeekSeconds;
    this.pendingSeekSeconds = null;

    const { default: Hls } = await import('hls.js');
    if (sequence !== this.attachSequence) {
      return;
    }

    if (Hls.isSupported()) {
      const nav =
        typeof navigator !== 'undefined'
          ? (navigator as Navigator & { deviceMemory?: number })
          : null;
      const hls = new Hls(
        buildLowMemoryHlsConfig({
          userAgent: nav?.userAgent ?? '',
          deviceMemoryGb: nav?.deviceMemory,
          videoHeight: untracked(() => this.details()?.height ?? null),
          startPosition: seekTarget,
        }),
      );
      this.hlsInstance = hls;

      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        if (video.textTracks) {
          this.applyExclusiveSubtitleMode(video, this.selectedSubtitleId());
        }
        if (this.activeResumeTargetSeconds === null) {
          this.statusMessage.set(null);
        }
        if (typeof video.play === 'function') {
          void Promise.resolve(video.play()).catch(() => undefined);
        }
      });

      hls.on(Hls.Events.LEVEL_UPDATED, (_event, data) => {
        if (this.activeResumeTargetSeconds === null) {
          return;
        }
        const target = this.activeResumeTargetSeconds;
        const total = data?.details?.totalduration ?? 0;
        const isEndList = data?.details?.live === false;
        if (total >= target || isEndList) {
          const clamped = total > 0 ? Math.min(target, Math.max(0, total - 1)) : target;
          if (Math.abs(video.currentTime - clamped) > 12) {
            video.currentTime = clamped;
          }
          this.activeResumeTargetSeconds = null;
          this.statusMessage.set(null);
          if (video.paused && typeof video.play === 'function') {
            void Promise.resolve(video.play()).catch(() => undefined);
          }
        }
      });

      let networkRetries = 0;
      let mediaRetries = 0;
      hls.on(Hls.Events.ERROR, (_event, data) => {
        if (!data.fatal) {
          return;
        }
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR && networkRetries < 2) {
          networkRetries++;
          hls.startLoad();
        } else if (data.type === Hls.ErrorTypes.MEDIA_ERROR && mediaRetries < 2) {
          mediaRetries++;
          hls.recoverMediaError();
        } else {
          this.fallbackToDirectStream(video, seekTarget);
        }
      });

      hls.loadSource(hlsUrl);
      hls.attachMedia(video);
      return;
    }

    if (
      typeof video.canPlayType === 'function' &&
      video.canPlayType('application/vnd.apple.mpegurl')
    ) {
      video.src = hlsUrl;
      this.applyDeferredSeek(video, seekTarget);
      return;
    }

    this.fallbackToDirectStream(video, seekTarget);
  }

  private fallbackToDirectStream(video: HTMLVideoElement, seekTarget: number | null): void {
    this.destroyHls();
    this.statusMessage.set(null);
    video.src = this.directStreamUrl();
    this.applyDeferredSeek(video, seekTarget);
  }

  private applyDeferredSeek(video: HTMLVideoElement, seekTarget: number | null): void {
    if (seekTarget === null || seekTarget <= 0) {
      return;
    }
    const seek = (): void => {
      video.currentTime = seekTarget;
      this.activeResumeTargetSeconds = null;
      this.statusMessage.set(null);
    };
    if (video.readyState >= 1) {
      seek();
    } else if (typeof video.addEventListener === 'function') {
      video.addEventListener('loadedmetadata', seek, { once: true });
    }
  }

  private applyExclusiveSubtitleMode(video: HTMLVideoElement, activeId: string | null): void {
    if (!video.textTracks) {
      return;
    }
    this.isApplyingTrackMode = true;
    try {
      for (let i = 0; i < video.textTracks.length; i++) {
        const desiredMode: TextTrackMode = activeId !== null && i === 0 ? 'showing' : 'disabled';
        if (video.textTracks[i].mode !== desiredMode) {
          video.textTracks[i].mode = desiredMode;
        }
      }
    } finally {
      this.isApplyingTrackMode = false;
    }
  }

  private applyCueAdjustmentsToVideo(
    video: HTMLVideoElement,
    offsetMs: number,
    verticalPosition: number,
    forceRepaint: boolean,
  ): void {
    if (!video.textTracks || video.textTracks.length === 0) {
      return;
    }
    const activeId = this.selectedSubtitleId() ?? '';
    let activeTrack: TextTrack | null = null;
    for (const track of video.textTracks) {
      if (track.mode === 'showing') {
        activeTrack = track;
        break;
      }
    }
    if (!activeTrack) {
      return;
    }

    const cueCount = activeTrack.cues?.length ?? 0;
    const adjustKey = `${activeId}:${cueCount}:${offsetMs}:${verticalPosition}`;
    if (adjustKey === this.lastCueAdjustKey) {
      return;
    }

    this.isApplyingTrackMode = true;
    try {
      const count = applyCueAdjustments(activeTrack, offsetMs, verticalPosition);
      this.lastCueAdjustKey = adjustKey;
      if (forceRepaint && count > 0 && activeTrack.mode === 'showing') {
        activeTrack.mode = 'hidden';
        activeTrack.mode = 'showing';
      }
    } finally {
      this.isApplyingTrackMode = false;
    }
  }

  private flashSubtitleStatus(message: string): void {
    this.statusMessage.set(message);
    this.clearSubtitleToastTimer();
    this.subtitleToastTimer = setTimeout(() => {
      if (this.statusMessage() === message) {
        this.statusMessage.set(null);
      }
    }, 1800);
  }

  private clearSubtitleToastTimer(): void {
    if (this.subtitleToastTimer !== null) {
      clearTimeout(this.subtitleToastTimer);
      this.subtitleToastTimer = null;
    }
  }

  private destroyHls(): void {
    this.attachSequence++;
    if (this.hlsInstance) {
      this.hlsInstance.stopLoad();
      this.hlsInstance.detachMedia();
      this.hlsInstance.destroy();
      this.hlsInstance = null;
    }
    this.attachedSourceUrl = null;
  }

  private releaseVideoElement(video: HTMLVideoElement | undefined): void {
    if (!video) {
      return;
    }
    if (typeof video.pause === 'function') {
      video.pause();
    }
    if (video.textTracks) {
      for (const track of video.textTracks) {
        track.mode = 'disabled';
      }
    }
    try {
      if ('srcObject' in video && video.srcObject !== null) {
        video.srcObject = null;
      }
    } catch {
      // Ignore readonly srcObject in minimal test DOMs
    }
    video.removeAttribute('src');
    if (typeof video.load === 'function') {
      video.load();
    }
  }

  private ensureTextTracksListener(textTracks: TextTrackList): void {
    if (this.listenedTextTracks === textTracks) {
      return;
    }
    this.detachTextTracksListener();
    if (typeof textTracks.addEventListener === 'function') {
      textTracks.addEventListener('change', this.onNativeTextTracksChange);
      this.listenedTextTracks = textTracks;
    }
  }

  private detachTextTracksListener(): void {
    if (
      this.listenedTextTracks &&
      typeof this.listenedTextTracks.removeEventListener === 'function'
    ) {
      this.listenedTextTracks.removeEventListener('change', this.onNativeTextTracksChange);
    }
    this.listenedTextTracks = null;
  }

  private exitFullscreen(): void {
    const doc = document as WebkitDocument;
    if (doc.fullscreenElement && doc.exitFullscreen) {
      void Promise.resolve(doc.exitFullscreen()).catch(() => undefined);
    } else if (doc.webkitFullscreenElement && doc.webkitExitFullscreen) {
      void Promise.resolve(doc.webkitExitFullscreen());
    }
  }

  private scheduleAutoHide(): void {
    this.clearHideTimer();
    if (!this.isPlaying() || this.settingsOpen()) {
      return;
    }
    this.hideTimer = setTimeout(() => {
      this.controlsVisible.set(false);
    }, OVERLAY_IDLE_MS);
  }

  private clearHideTimer(): void {
    if (this.hideTimer !== null) {
      clearTimeout(this.hideTimer);
      this.hideTimer = null;
    }
  }
}
