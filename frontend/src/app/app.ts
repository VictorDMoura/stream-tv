import {
  Component,
  ElementRef,
  HostListener,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { MediaItem } from './media/media.models';
import { MediaService } from './media/media.service';

const WEBOS_BACK_KEY_CODE = 461;
const SEEK_STEP_SECONDS = 10;

@Component({
  selector: 'app-root',
  styleUrl: './app.scss',
  templateUrl: './app.html',
})
export class App implements OnInit {
  private readonly mediaService = inject(MediaService);

  protected readonly items = signal<MediaItem[]>([]);
  protected readonly loading = signal(false);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly selectedItem = signal<MediaItem | null>(null);

  protected readonly videoPlayer = viewChild<ElementRef<HTMLVideoElement>>('videoPlayer');

  protected readonly activeStreamUrl = computed(() => {
    const current = this.selectedItem();
    return current ? this.mediaService.getStreamUrl(current.id) : null;
  });

  ngOnInit(): void {
    this.loadCatalog();
  }

  protected loadCatalog(): void {
    this.loading.set(true);
    this.errorMessage.set(null);

    this.mediaService.listMedia().subscribe({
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

  protected playItem(item: MediaItem): void {
    this.selectedItem.set(item);
  }

  protected closePlayer(): void {
    const video = this.videoPlayer()?.nativeElement;
    if (video) {
      video.pause();
    }
    this.selectedItem.set(null);
  }

  protected formatBytes(bytes: number): string {
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    const units = ['KB', 'MB', 'GB', 'TB'];
    let value = bytes / 1024;
    let unitIndex = 0;
    while (value >= 1024 && unitIndex < units.length - 1) {
      value /= 1024;
      unitIndex++;
    }
    return `${value.toFixed(value >= 10 ? 1 : 2)} ${units[unitIndex]}`;
  }

  @HostListener('window:keydown', ['$event'])
  protected handleRemoteKey(event: KeyboardEvent): void {
    const isBackKey =
      event.key === 'Escape' ||
      event.key === 'Backspace' ||
      event.key === 'GoBack' ||
      event.keyCode === WEBOS_BACK_KEY_CODE;

    if (this.selectedItem()) {
      if (isBackKey) {
        event.preventDefault();
        this.closePlayer();
        return;
      }

      const video = this.videoPlayer()?.nativeElement;
      if (!video) {
        return;
      }

      if (event.key === 'ArrowRight') {
        event.preventDefault();
        video.currentTime = Math.min(
          video.duration || Infinity,
          video.currentTime + SEEK_STEP_SECONDS,
        );
      } else if (event.key === 'ArrowLeft') {
        event.preventDefault();
        video.currentTime = Math.max(0, video.currentTime - SEEK_STEP_SECONDS);
      }
      return;
    }

    if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
      this.moveFocus(1);
    } else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
      this.moveFocus(-1);
    }
  }

  private moveFocus(direction: 1 | -1): void {
    const focusables = Array.from(
      document.querySelectorAll<HTMLElement>('[data-tv-focusable="true"]'),
    );
    if (focusables.length === 0) {
      return;
    }
    const currentIndex = focusables.indexOf(document.activeElement as HTMLElement);
    const nextIndex =
      currentIndex === -1 ? 0 : (currentIndex + direction + focusables.length) % focusables.length;
    focusables[nextIndex].focus();
  }
}
