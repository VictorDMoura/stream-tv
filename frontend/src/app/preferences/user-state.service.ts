import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { MediaService } from '../media/media.service';
import {
  DEFAULT_USER_PREFERENCES,
  PlaybackProgress,
  UpdateProgressRequest,
  UserPreferences,
  clampSubtitleVerticalPosition,
} from './user-preferences.models';

@Injectable({ providedIn: 'root' })
export class UserStateService {
  private readonly http = inject(HttpClient);
  private readonly mediaService = inject(MediaService);
  private readonly destroyRef = inject(DestroyRef);

  readonly preferences = signal<UserPreferences>(DEFAULT_USER_PREFERENCES);
  readonly progressById = signal<Record<string, PlaybackProgress>>({});
  readonly saveStatus = signal<'idle' | 'saving' | 'saved' | 'error'>('idle');

  private saveStatusTimer: ReturnType<typeof setTimeout> | null = null;
  private prefsLoadSub: Subscription | null = null;
  private progressLoadSub: Subscription | null = null;
  private prefsSaveSub: Subscription | null = null;
  private readonly progressSaveSubs = new Map<string, Subscription>();

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.clearSaveTimer();
      this.prefsLoadSub?.unsubscribe();
      this.progressLoadSub?.unsubscribe();
      this.prefsSaveSub?.unsubscribe();
      for (const sub of this.progressSaveSubs.values()) {
        sub.unsubscribe();
      }
      this.progressSaveSubs.clear();
    });
  }

  loadAll(): void {
    const base = this.mediaService.getApiBaseUrl();
    this.prefsLoadSub?.unsubscribe();
    this.prefsLoadSub = this.http.get<UserPreferences>(`${base}/api/preferences`).subscribe({
      next: (prefs) => {
        if (prefs) {
          this.preferences.set(this.normalizePreferences(prefs));
        }
      },
      error: () => {
        // Keep defaults gracefully when offline or mocked
      },
    });

    this.progressLoadSub?.unsubscribe();
    this.progressLoadSub = this.http.get<PlaybackProgress[]>(`${base}/api/progress`).subscribe({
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

  previewPreferences(patch: Partial<UserPreferences>): void {
    const next = this.normalizePreferences({ ...this.preferences(), ...patch });
    this.preferences.set(next);
  }

  updatePreferences(patch: Partial<UserPreferences>): void {
    const next = this.normalizePreferences({ ...this.preferences(), ...patch });
    this.preferences.set(next);
    this.saveStatus.set('saving');
    this.clearSaveTimer();

    const base = this.mediaService.getApiBaseUrl();
    this.prefsSaveSub?.unsubscribe();
    this.prefsSaveSub = this.http.put<UserPreferences>(`${base}/api/preferences`, next).subscribe({
      next: (saved) => {
        this.preferences.set(this.normalizePreferences(saved));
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
    this.progressSaveSubs.get(mediaId)?.unsubscribe();
    const sub = this.http
      .put<PlaybackProgress>(`${base}/api/progress/${encodeURIComponent(mediaId)}`, request)
      .subscribe({
        next: (saved) => {
          this.progressById.update((current) => ({ ...current, [mediaId]: saved }));
          this.progressSaveSubs.delete(mediaId);
        },
        error: () => {
          this.progressSaveSubs.delete(mediaId);
        },
      });
    this.progressSaveSubs.set(mediaId, sub);
  }

  clearProgress(mediaId: string): void {
    this.progressSaveSubs.get(mediaId)?.unsubscribe();
    this.progressSaveSubs.delete(mediaId);
    this.progressById.update((current) => {
      const copy = { ...current };
      delete copy[mediaId];
      return copy;
    });

    const base = this.mediaService.getApiBaseUrl();
    const sub = this.http.delete(`${base}/api/progress/${encodeURIComponent(mediaId)}`).subscribe({
      next: () => {
        this.progressSaveSubs.delete(mediaId);
      },
      error: () => {
        this.progressSaveSubs.delete(mediaId);
      },
    });
    this.progressSaveSubs.set(mediaId, sub);
  }

  getProgress(mediaId: string): PlaybackProgress | null {
    return this.progressById()[mediaId] ?? null;
  }

  private normalizePreferences(prefs: Partial<UserPreferences>): UserPreferences {
    const merged: UserPreferences = { ...DEFAULT_USER_PREFERENCES, ...prefs };
    return {
      ...merged,
      subtitleVerticalPosition: clampSubtitleVerticalPosition(merged.subtitleVerticalPosition),
    };
  }

  private clearSaveTimer(): void {
    if (this.saveStatusTimer !== null) {
      clearTimeout(this.saveStatusTimer);
      this.saveStatusTimer = null;
    }
  }
}
