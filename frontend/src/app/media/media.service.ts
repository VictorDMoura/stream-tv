import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { MediaItem } from './media.models';

const API_BASE_STORAGE_KEY = 'streamtv.apiBaseUrl';

@Injectable({ providedIn: 'root' })
export class MediaService {
  private readonly http = inject(HttpClient);

  getApiBaseUrl(): string {
    if (typeof window === 'undefined') {
      return '';
    }
    const queryOverride = new URLSearchParams(window.location.search).get('api');
    if (queryOverride) {
      return queryOverride.replace(/\/+$/, '');
    }
    const stored = window.localStorage?.getItem(API_BASE_STORAGE_KEY);
    return stored ? stored.replace(/\/+$/, '') : '';
  }

  listMedia(): Observable<MediaItem[]> {
    return this.http.get<MediaItem[]>(`${this.getApiBaseUrl()}/api/media`);
  }

  getStreamUrl(id: string): string {
    return `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(id)}/stream`;
  }
}
