import {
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
  viewChild,
} from '@angular/core';
import { DurationPipe } from '../media/duration.pipe';
import { FileSizePipe } from '../media/file-size.pipe';
import { MediaDetails, MediaItem, SubtitleTrack } from '../media/media.models';
import { MediaService } from '../media/media.service';
import { WEBOS_KEY_CODES, isBackKey, isBlueKey, isRedKey, isYellowKey } from './remote-keys';

const SEEK_STEP_SECONDS = 10;
const OVERLAY_IDLE_MS = 3500;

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
  host: {
    '(window:keydown)': 'handleRemoteKey($event)',
    '(document:fullscreenchange)': 'syncFullscreenState()',
    '(document:webkitfullscreenchange)': 'syncFullscreenState()',
  },
})
export class CinemaPlayer {
  private readonly mediaService = inject(MediaService);
  private readonly destroyRef = inject(DestroyRef);

  readonly media = input.required<MediaItem>();
  readonly closed = output<void>();

  protected readonly playerContainer = viewChild<ElementRef<HTMLElement>>('playerContainer');
  protected readonly videoPlayer = viewChild<ElementRef<HTMLVideoElement>>('videoPlayer');

  protected readonly details = signal<MediaDetails | null>(null);
  protected readonly selectedSubtitleId = signal<string | null>(null);
  protected readonly isFullscreen = signal(false);
  protected readonly controlsVisible = signal(true);
  protected readonly isPlaying = signal(true);

  private hideTimer: ReturnType<typeof setTimeout> | null = null;

  protected readonly streamUrl = computed(() => this.mediaService.getStreamUrl(this.media().id));

  protected readonly selectableSubtitles = computed<SubtitleTrack[]>(() => {
    const info = this.details();
    return info ? info.subtitles.filter((sub) => sub.textBased) : [];
  });

  protected readonly activeSubtitleLabel = computed(() => {
    const activeId = this.selectedSubtitleId();
    if (!activeId) {
      return 'Desativada';
    }
    const found = this.selectableSubtitles().find((sub) => sub.id === activeId);
    return found ? found.label : 'Desativada';
  });

  protected readonly resolutionBadge = computed(() => {
    const height = this.details()?.height;
    return height ? `${height}p` : null;
  });

  protected readonly audioCountLabel = computed(() => {
    const count = this.details()?.audioTracks.length ?? 0;
    if (count <= 0) {
      return null;
    }
    return count === 1 ? '1 áudio' : `${count} áudios`;
  });

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.clearHideTimer();
    });

    effect((onCleanup) => {
      const current = this.media();
      const sub = this.mediaService.getMediaDetails(current.id).subscribe({
        next: (mediaDetails) => {
          this.details.set(mediaDetails);
          const defaultSub = mediaDetails.subtitles.find((s) => s.textBased && s.defaultTrack);
          this.selectedSubtitleId.set(defaultSub ? defaultSub.id : null);
        },
        error: () => {
          this.details.set(null);
          this.selectedSubtitleId.set(null);
        },
      });
      this.revealControls();
      onCleanup(() => sub.unsubscribe());
    });

    afterRenderEffect({
      write: () => {
        const video = this.videoPlayer()?.nativeElement;
        const tracks = this.selectableSubtitles();
        const activeId = this.selectedSubtitleId();
        if (!video?.textTracks) {
          return;
        }
        const activeIndex = activeId ? tracks.findIndex((t) => t.id === activeId) : -1;
        for (let i = 0; i < video.textTracks.length; i++) {
          video.textTracks[i].mode = i === activeIndex ? 'showing' : 'hidden';
        }
      },
    });
  }

  protected subtitleUrl(trackId: string): string {
    return this.mediaService.getSubtitleUrl(this.media().id, trackId);
  }

  protected cycleSubtitle(): void {
    const tracks = this.selectableSubtitles();
    if (tracks.length === 0) {
      return;
    }
    const currentId = this.selectedSubtitleId();
    if (!currentId) {
      this.selectedSubtitleId.set(tracks[0].id);
    } else {
      const currentIndex = tracks.findIndex((t) => t.id === currentId);
      const nextTrack = tracks[currentIndex + 1];
      this.selectedSubtitleId.set(nextTrack ? nextTrack.id : null);
    }
    this.revealControls();
  }

  protected toggleFullscreen(): void {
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
      void Promise.resolve(container.requestFullscreen()).catch(() => undefined);
    } else if (container?.webkitRequestFullscreen) {
      void Promise.resolve(container.webkitRequestFullscreen());
    } else if (video?.webkitEnterFullscreen) {
      video.webkitEnterFullscreen();
    }
  }

  protected toggleControls(): void {
    if (this.controlsVisible()) {
      this.clearHideTimer();
      this.controlsVisible.set(false);
    } else {
      this.revealControls();
    }
  }

  protected closePlayer(): void {
    this.clearHideTimer();
    this.exitFullscreen();
    const video = this.videoPlayer()?.nativeElement;
    if (video && typeof video.pause === 'function') {
      video.pause();
    }
    this.closed.emit();
  }

  protected revealControls(): void {
    this.controlsVisible.set(true);
    this.scheduleAutoHide();
  }

  protected onPlay(): void {
    this.isPlaying.set(true);
    this.scheduleAutoHide();
  }

  protected onPause(): void {
    this.isPlaying.set(false);
    this.clearHideTimer();
    this.controlsVisible.set(true);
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
      this.closePlayer();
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
      video.currentTime = Math.min(
        video.duration || Infinity,
        video.currentTime + SEEK_STEP_SECONDS,
      );
    } else if (event.key === 'ArrowLeft' || event.keyCode === WEBOS_KEY_CODES.REWIND) {
      event.preventDefault();
      video.currentTime = Math.max(0, video.currentTime - SEEK_STEP_SECONDS);
    }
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
    if (!this.isPlaying()) {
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
