import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { MediaDetails, MediaItem } from './media.models';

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

  listMedia(refresh = false): Observable<MediaItem[]> {
    const suffix = refresh ? '?refresh=true' : '';
    return this.http.get<MediaItem[]>(`${this.getApiBaseUrl()}/api/media${suffix}`);
  }

  getMediaDetails(id: string): Observable<MediaDetails> {
    return this.http.get<MediaDetails>(
      `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(id)}`,
    );
  }

  getStreamUrl(id: string): string {
    return `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(id)}/stream`;
  }

  getHlsPlaylistUrl(mediaId: string, audioIndex: number): string {
    return `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(mediaId)}/hls/${audioIndex}/index.m3u8`;
  }

  getSubtitleUrl(mediaId: string, trackId: string): string {
    return `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(mediaId)}/subtitles/${encodeURIComponent(trackId)}`;
  }

  getPreviewFrameUrl(mediaId: string): string {
    return `${this.getApiBaseUrl()}/api/media/${encodeURIComponent(mediaId)}/preview-frame`;
  }
}
