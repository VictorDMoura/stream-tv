import { Pipe, PipeTransform } from '@angular/core';
import { formatDuration } from './formatters';

@Pipe({ name: 'duration' })
export class DurationPipe implements PipeTransform {
  transform(seconds: number | null | undefined): string {
    return formatDuration(seconds);
  }
}
