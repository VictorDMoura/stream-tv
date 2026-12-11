import { Component, OnInit, inject, signal } from '@angular/core';
import { FileSizePipe } from './media/file-size.pipe';
import { MediaItem } from './media/media.models';
import { MediaService } from './media/media.service';
import { CinemaPlayer } from './player/cinema-player';

@Component({
  selector: 'app-root',
  imports: [CinemaPlayer, FileSizePipe],
  styleUrl: './app.scss',
  templateUrl: './app.html',
  host: {
    '(window:keydown)': 'handleCatalogKey($event)',
  },
})
export class App implements OnInit {
  private readonly mediaService = inject(MediaService);

  protected readonly items = signal<MediaItem[]>([]);
  protected readonly loading = signal(false);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly selectedItem = signal<MediaItem | null>(null);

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
    this.selectedItem.set(null);
  }

  protected handleCatalogKey(event: KeyboardEvent): void {
    if (this.selectedItem()) {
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
