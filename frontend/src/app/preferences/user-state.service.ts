import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { MediaService } from '../media/media.service';
import {
  DEFAULT_USER_PREFERENCES,
  PlaybackProgress,
  UpdateProgressRequest,
  UserPreferences,
} from './user-preferences.models';

@Injectable({ providedIn: 'root' })
export class UserStateService {
  private readonly http = inject(HttpClient);
  private readonly mediaService = inject(MediaService);

  readonly preferences = signal<UserPreferences>(DEFAULT_USER_PREFERENCES);
  readonly progressById = signal<Record<string, PlaybackProgress>>({});
  readonly saveStatus = signal<'idle' | 'saving' | 'saved' | 'error'>('idle');

  private saveStatusTimer: ReturnType<typeof setTimeout> | null = null;

  loadAll(): void {
    const base = this.mediaService.getApiBaseUrl();
    this.http.get<UserPreferences>(`${base}/api/preferences`).subscribe({
      next: (prefs) => {
        if (prefs) {
          this.preferences.set({ ...DEFAULT_USER_PREFERENCES, ...prefs });
        }
      },
      error: () => {
        // Keep defaults gracefully when offline or mocked
      },
    });

    this.http.get<PlaybackProgress[]>(`${base}/api/progress`).subscribe({
      next: (list) => {
        const mapped: Record<string, PlaybackProgress> = {};
        for (const item of list ?? []) {
          mapped[item.mediaId] = item;
        }
        this.progressById.set(mapped);
      },
      error: () => {
        // Keep empty progress gracefully
      },
    });
  }

  updatePreferences(patch: Partial<UserPreferences>): void {
    const next: UserPreferences = { ...this.preferences(), ...patch };
    this.preferences.set(next);
    this.saveStatus.set('saving');
    this.clearSaveTimer();

    const base = this.mediaService.getApiBaseUrl();
    this.http.put<UserPreferences>(`${base}/api/preferences`, next).subscribe({
      next: (saved) => {
        this.preferences.set({ ...DEFAULT_USER_PREFERENCES, ...saved });
        this.saveStatus.set('saved');
        this.saveStatusTimer = setTimeout(() => this.saveStatus.set('idle'), 2200);
      },
      error: () => {
        this.saveStatus.set('error');
      },
    });
  }

  saveProgress(mediaId: string, request: UpdateProgressRequest): void {
    const completed =
      request.durationSeconds > 0 && request.positionSeconds / request.durationSeconds >= 0.95;
    const optimistic: PlaybackProgress = {
      mediaId,
      positionSeconds: request.positionSeconds,
      durationSeconds: request.durationSeconds,
      audioIndex: request.audioIndex,
      subtitleId: request.subtitleId,
      subtitleOffsetMs: request.subtitleOffsetMs ?? 0,
      completed,
      updatedAt: new Date().toISOString(),
    };
    this.progressById.update((current) => ({ ...current, [mediaId]: optimistic }));

    const base = this.mediaService.getApiBaseUrl();
    this.http
      .put<PlaybackProgress>(`${base}/api/progress/${encodeURIComponent(mediaId)}`, request)
      .subscribe({
        next: (saved) => {
          this.progressById.update((current) => ({ ...current, [mediaId]: saved }));
        },
        error: () => {
          // Best-effort persistence
        },
      });
  }

  clearProgress(mediaId: string): void {
    this.progressById.update((current) => {
      const copy = { ...current };
      delete copy[mediaId];
      return copy;
    });

    const base = this.mediaService.getApiBaseUrl();
    this.http.delete(`${base}/api/progress/${encodeURIComponent(mediaId)}`).subscribe({
      error: () => {
        // Best-effort cleanup
      },
    });
  }

  getProgress(mediaId: string): PlaybackProgress | null {
    return this.progressById()[mediaId] ?? null;
  }

  private clearSaveTimer(): void {
    if (this.saveStatusTimer !== null) {
      clearTimeout(this.saveStatusTimer);
      this.saveStatusTimer = null;
    }
  }
}
