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
  untracked,
  viewChild,
} from '@angular/core';
import type Hls from 'hls.js';
import { DurationPipe } from '../media/duration.pipe';
import { FileSizePipe } from '../media/file-size.pipe';
import { AudioTrack, MediaDetails, MediaItem, SubtitleTrack } from '../media/media.models';
import { MediaService } from '../media/media.service';
import {
  WEBOS_KEY_CODES,
  isBackKey,
  isBlueKey,
  isGreenKey,
  isRedKey,
  isYellowKey,
} from './remote-keys';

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
  protected readonly selectedAudioIndex = signal<number | null>(null);
  protected readonly selectedSubtitleId = signal<string | null>(null);
  protected readonly isFullscreen = signal(false);
  protected readonly controlsVisible = signal(true);
  protected readonly isPlaying = signal(true);
  protected readonly statusMessage = signal<string | null>('Carregando vídeo...');

  private hideTimer: ReturnType<typeof setTimeout> | null = null;
  private hlsInstance: Hls | null = null;
  private attachedSourceUrl: string | null = null;
  private pendingSeekSeconds: number | null = null;
  private attachSequence = 0;
  private isApplyingTrackMode = false;
  private listenedTextTracks: TextTrackList | null = null;

  private readonly onNativeTextTracksChange = (): void => {
    if (this.isApplyingTrackMode) {
      return;
    }
    const video = this.videoPlayer()?.nativeElement;
    if (!video?.textTracks) {
      return;
    }
    const tracks = this.selectableSubtitles();
    let showingIndex = -1;
    for (let i = 0; i < video.textTracks.length; i++) {
      if (video.textTracks[i].mode === 'showing') {
        showingIndex = i;
        break;
      }
    }
    const nextId =
      showingIndex >= 0 && showingIndex < tracks.length ? tracks[showingIndex].id : null;
    if (this.selectedSubtitleId() !== nextId) {
      this.selectedSubtitleId.set(nextId);
    }
  };

  protected readonly directStreamUrl = computed(() =>
    this.mediaService.getStreamUrl(this.media().id),
  );

  protected readonly activeHlsUrl = computed(() => {
    const audioIndex = this.selectedAudioIndex();
    if (audioIndex === null) {
      return null;
    }
    return this.mediaService.getHlsPlaylistUrl(this.media().id, audioIndex);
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

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.clearHideTimer();
      this.destroyHls();
      this.detachTextTracksListener();
    });

    effect((onCleanup) => {
      const mediaId = this.media().id;
      untracked(() => this.revealControls());

      const sub = this.mediaService.getMediaDetails(mediaId).subscribe({
        next: (mediaDetails) => {
          this.details.set(mediaDetails);
          const defaultAudio =
            mediaDetails.audioTracks.find((a) => a.defaultTrack) ?? mediaDetails.audioTracks[0];
          this.selectedAudioIndex.set(defaultAudio ? defaultAudio.audioIndex : 0);

          const defaultSub = mediaDetails.subtitles.find((s) => s.textBased && s.defaultTrack);
          this.selectedSubtitleId.set(defaultSub ? defaultSub.id : null);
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
        const tracks = this.selectableSubtitles();
        const activeId = this.selectedSubtitleId();
        if (!video?.textTracks) {
          return;
        }
        this.ensureTextTracksListener(video.textTracks);
        const activeIndex = activeId ? tracks.findIndex((t) => t.id === activeId) : -1;
        this.isApplyingTrackMode = true;
        try {
          for (let i = 0; i < video.textTracks.length; i++) {
            const desiredMode: TextTrackMode = i === activeIndex ? 'showing' : 'disabled';
            if (video.textTracks[i].mode !== desiredMode) {
              video.textTracks[i].mode = desiredMode;
            }
          }
        } finally {
          this.isApplyingTrackMode = false;
        }
      },
    });
  }

  protected subtitleUrl(trackId: string): string {
    return this.mediaService.getSubtitleUrl(this.media().id, trackId);
  }

  protected cycleAudioTrack(): void {
    const tracks = this.audioTracks();
    if (tracks.length <= 1) {
      return;
    }
    const video = this.videoPlayer()?.nativeElement;
    if (video && Number.isFinite(video.currentTime) && video.currentTime > 1) {
      this.pendingSeekSeconds = video.currentTime;
    }
    const currentIndex = this.selectedAudioIndex() ?? tracks[0].audioIndex;
    const pos = tracks.findIndex((t) => t.audioIndex === currentIndex);
    const next = tracks[(pos + 1) % tracks.length];
    this.statusMessage.set(`Trocando áudio para ${this.formatAudioLabel(next)}...`);
    this.selectedAudioIndex.set(next.audioIndex);
    this.revealControls();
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

  protected blockContextMenu(event: Event): void {
    event.preventDefault();
  }

  protected closePlayer(): void {
    this.clearHideTimer();
    this.exitFullscreen();
    this.destroyHls();
    this.detachTextTracksListener();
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

  protected onCanPlay(): void {
    this.statusMessage.set(null);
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

  private async attachSource(video: HTMLVideoElement, hlsUrl: string): Promise<void> {
    this.destroyHls();
    this.attachedSourceUrl = hlsUrl;
    const sequence = ++this.attachSequence;
    const seekTarget = this.pendingSeekSeconds;
    this.pendingSeekSeconds = null;

    const { default: Hls } = await import('hls.js');
    if (sequence !== this.attachSequence) {
      return;
    }

    if (Hls.isSupported()) {
      const hls = new Hls({
        enableWorker: true,
        backBufferLength: 60,
        startPosition: seekTarget ?? -1,
      });
      this.hlsInstance = hls;

      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        this.statusMessage.set(null);
        if (typeof video.play === 'function') {
          void Promise.resolve(video.play()).catch(() => undefined);
        }
      });

      let networkRetries = 0;
      hls.on(Hls.Events.ERROR, (_event, data) => {
        if (!data.fatal) {
          return;
        }
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR && networkRetries < 2) {
          networkRetries++;
          hls.startLoad();
        } else if (data.type === Hls.ErrorTypes.MEDIA_ERROR) {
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
      if (seekTarget !== null) {
        video.currentTime = seekTarget;
      }
      return;
    }

    this.fallbackToDirectStream(video, seekTarget);
  }

  private fallbackToDirectStream(video: HTMLVideoElement, seekTarget: number | null): void {
    this.destroyHls();
    this.statusMessage.set(null);
    video.src = this.directStreamUrl();
    if (seekTarget !== null) {
      video.currentTime = seekTarget;
    }
  }

  private destroyHls(): void {
    this.attachSequence++;
    if (this.hlsInstance) {
      this.hlsInstance.destroy();
      this.hlsInstance = null;
    }
    this.attachedSourceUrl = null;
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

  private formatAudioLabel(track: AudioTrack): string {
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
