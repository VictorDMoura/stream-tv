import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MediaCardView } from './catalog-helpers';
import { FileSizePipe } from './file-size.pipe';

@Component({
  selector: 'app-media-card',
  imports: [FileSizePipe],
  templateUrl: './media-card.html',
  styleUrl: './media-card.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MediaCard {
  readonly card = input.required<MediaCardView>();
  readonly subLabel = input<string | null>(null);
  readonly progressPercent = input<number | null>(null);
  readonly selected = output<void>();
  readonly focused = output<void>();
}
