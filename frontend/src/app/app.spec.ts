import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { App } from './app';
import { MediaDetails, MediaItem } from './media/media.models';
import {
  DEFAULT_USER_PREFERENCES,
  PlaybackProgress,
  UserPreferences,
} from './preferences/user-preferences.models';

describe('App', () => {
  let httpMock: HttpTestingController;

  const sampleMedia: MediaItem[] = [
    {
      id: 'abc123',
      title: 'Interstellar Demo 2014 1080p x264 DUAL',
      fileName: 'Interstellar_Demo.mp4',
      folder: '',
      contentType: 'video/mp4',
      sizeBytes: 2_097_152,
      extension: 'mp4',
      lastModified: '2026-12-11T10:00:00Z',
    },
    {
      id: 'ep1',
      title: 'Dark - 01 1080p x265',
      fileName: 'Dark_01.mkv',
      folder: 'Series/Dark',
      contentType: 'video/x-matroska',
      sizeBytes: 1_048_576,
      extension: 'mkv',
      lastModified: '2026-12-11T10:00:00Z',
    },
    {
      id: 'ep2',
      title: 'Dark - 02 1080p x265',
      fileName: 'Dark_02.mkv',
      folder: 'Series/Dark',
      contentType: 'video/x-matroska',
      sizeBytes: 1_048_576,
      extension: 'mkv',
      lastModified: '2026-12-11T10:00:00Z',
    },
  ];

  const sampleDetails: MediaDetails = {
    ...sampleMedia[0],
    durationSeconds: 3600,
    width: 1920,
    height: 1080,
    videoCodec: 'h264',
    pixelFormat: 'yuv420p',
    audioTracks: [],
    subtitles: [],
  };

  function flushInitialBootstrap(
    media: MediaItem[] = sampleMedia,
    prefs: UserPreferences = DEFAULT_USER_PREFERENCES,
    progress: PlaybackProgress[] = [],
  ): void {
    httpMock.expectOne('/api/preferences').flush(prefs);
    httpMock.expectOne('/api/progress').flush(progress);
    const mediaReq = httpMock.expectOne('/api/media');
    expect(mediaReq.request.method).toBe('GET');
    mediaReq.flush(media);
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('loads catalog with Cinema Obsidian hero spotlight and series collections', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.hero-title')?.textContent).toContain('Interstellar Demo');
    expect(compiled.querySelector('.folder-name')?.textContent).toContain('Series / Dark');
    expect(compiled.querySelector('.media-title')?.textContent).toContain('Interstellar Demo');
    expect(compiled.querySelector('.media-size')?.textContent).toContain('2.00 MB');
  });

  it('renders Continue Watching row and hero resume label when saved progress exists', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap(sampleMedia, DEFAULT_USER_PREFERENCES, [
      {
        mediaId: 'abc123',
        positionSeconds: 1270,
        durationSeconds: 3600,
        audioIndex: 0,
        subtitleId: null,
        completed: false,
        updatedAt: '2026-12-12T12:00:00Z',
      },
    ]);

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.hero-cta')?.textContent).toContain('Continuar de 21:10');
    expect(compiled.textContent).toContain('Continuar assistindo');
    expect(compiled.textContent).toContain('Retomar de 21:10');
    expect(compiled.querySelector('.card-progress-fill')).toBeTruthy();
  });

  it('navigates into Settings view with live subtitle preview', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    const settingsBtn = Array.from(compiled.querySelectorAll<HTMLButtonElement>('.nav-item')).find(
      (btn) => btn.textContent?.includes('Configurações'),
    );
    expect(settingsBtn).toBeTruthy();
    settingsBtn?.click();
    fixture.detectChanges();

    expect(compiled.querySelector('app-settings-view')).toBeTruthy();
    expect(compiled.querySelector('.preview-stage')).toBeTruthy();
  });

  it('navigates into a folder collection and returns on remote Back key', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    const folderCard = compiled.querySelector('.folder-card') as HTMLButtonElement;
    folderCard.click();
    fixture.detectChanges();

    expect(compiled.querySelector('.folder-heading h2')?.textContent).toContain('Series / Dark');
    expect(compiled.querySelectorAll('.media-card').length).toBe(2);

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();

    expect(compiled.querySelector('.folder-heading')).toBeNull();
    expect(compiled.querySelectorAll('.folder-card').length).toBe(2);
  });

  it('filters catalog items in real time from the Search section', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    const navButtons = Array.from(compiled.querySelectorAll<HTMLButtonElement>('.nav-item'));
    const searchBtn = navButtons.find((btn) => btn.textContent?.includes('Buscar'));
    expect(searchBtn).toBeTruthy();
    searchBtn?.click();
    fixture.detectChanges();

    const input = compiled.querySelector<HTMLInputElement>('#catalog-search');
    expect(input).toBeTruthy();
    if (input) {
      input.value = 'Dark 02';
      input.dispatchEvent(new Event('input'));
    }
    fixture.detectChanges();

    const titles = Array.from(compiled.querySelectorAll('.media-title')).map((el) =>
      el.textContent?.trim(),
    );
    expect(titles).toEqual(['Dark - 02']);
  });

  it('opens cinema player with stream URL and closes on remote Back key', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const card = fixture.nativeElement.querySelector('.media-card') as HTMLButtonElement;
    card.click();
    fixture.detectChanges();

    httpMock.expectOne('/api/media/abc123').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const video = fixture.nativeElement.querySelector('video') as HTMLVideoElement;
    expect(video).toBeTruthy();
    await vi.waitFor(() => {
      expect(video.getAttribute('src')).toBe('/api/media/abc123/stream');
    });

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('video')).toBeNull();
    expect(fixture.nativeElement.querySelector('.media-card')).toBeTruthy();
  });

  it('pushes history state on playback and returns to catalog home on browser Back (popstate)', async () => {
    const pushSpy = vi.spyOn(window.history, 'pushState');
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const card = fixture.nativeElement.querySelector('.media-card') as HTMLButtonElement;
    card.click();
    fixture.detectChanges();

    httpMock.expectOne('/api/media/abc123').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    expect(pushSpy).toHaveBeenCalledWith(
      expect.objectContaining({ streamTv: true, view: 'player', mediaId: 'abc123' }),
      '',
    );
    expect(fixture.nativeElement.querySelector('video')).toBeTruthy();

    window.dispatchEvent(
      new PopStateEvent('popstate', {
        state: {
          streamTv: true,
          view: 'catalog',
          section: 'home',
          folderKey: null,
          mediaId: null,
        },
      }),
    );
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('video')).toBeNull();
    expect(fixture.nativeElement.querySelector('.hero-title')?.textContent).toContain(
      'Interstellar Demo',
    );
    pushSpy.mockRestore();
  });

  it('returns to home view on browser Back (popstate) from Settings section', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    flushInitialBootstrap();

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    const settingsBtn = Array.from(compiled.querySelectorAll<HTMLButtonElement>('.nav-item')).find(
      (btn) => btn.textContent?.includes('Configurações'),
    );
    settingsBtn?.click();
    fixture.detectChanges();
    expect(compiled.querySelector('app-settings-view')).toBeTruthy();

    window.dispatchEvent(
      new PopStateEvent('popstate', {
        state: {
          streamTv: true,
          view: 'catalog',
          section: 'home',
          folderKey: null,
          mediaId: null,
        },
      }),
    );
    fixture.detectChanges();

    expect(compiled.querySelector('app-settings-view')).toBeNull();
    expect(compiled.querySelector('.hero-banner')).toBeTruthy();
  });
});
