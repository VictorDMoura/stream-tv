import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { MediaDetails, MediaItem } from '../media/media.models';
import { UserStateService } from '../preferences/user-state.service';
import { CinemaPlayer } from './cinema-player';

describe('CinemaPlayer', () => {
  let httpMock: HttpTestingController;

  const sampleItem: MediaItem = {
    id: 'vid-1',
    title: 'Resident Evil',
    fileName: 'Resident_Evil.mkv',
    folder: '',
    contentType: 'video/x-matroska',
    sizeBytes: 2_015_083_100,
    extension: 'mkv',
    lastModified: '2026-12-11T10:00:00Z',
  };

  const sampleDetails: MediaDetails = {
    ...sampleItem,
    durationSeconds: 7325,
    width: 1920,
    height: 1080,
    videoCodec: 'h264',
    pixelFormat: 'yuv420p',
    audioTracks: [
      {
        streamIndex: 1,
        audioIndex: 0,
        codec: 'eac3',
        language: 'por',
        title: 'Dublado',
        channels: 6,
        defaultTrack: true,
      },
      {
        streamIndex: 2,
        audioIndex: 1,
        codec: 'eac3',
        language: 'eng',
        title: 'Original',
        channels: 6,
        defaultTrack: false,
      },
    ],
    subtitles: [
      {
        id: 'ext-1',
        source: 'EXTERNAL',
        streamIndex: null,
        codec: 'subrip',
        language: 'pt-BR',
        label: 'PT-BR (SRT)',
        textBased: true,
        defaultTrack: true,
      },
      {
        id: 'emb-1',
        source: 'EMBEDDED',
        streamIndex: 4,
        codec: 'hdmv_pgs_subtitle',
        language: 'eng',
        label: 'ENG [imagem]',
        textBased: false,
        defaultTrack: false,
      },
    ],
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CinemaPlayer],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    vi.useRealTimers();
    httpMock.verify();
  });

  it('loads metadata, renders subtitles and dual audio selector, and hardens video element', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    const req = httpMock.expectOne('/api/media/vid-1');
    req.flush(sampleDetails);

    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;
    expect(video.getAttribute('controlsList')).toContain('nodownload');
    expect(video.getAttribute('controlsList')).toContain('noremoteplayback');
    expect(video.hasAttribute('disablePictureInPicture')).toBe(true);
    expect(video.classList.contains('cue-color-white')).toBe(true);
    expect(video.classList.contains('cue-size-medium')).toBe(true);
    expect(video.classList.contains('cue-bg-dark')).toBe(true);

    const contextEvent = new MouseEvent('contextmenu', { cancelable: true });
    video.dispatchEvent(contextEvent);
    expect(contextEvent.defaultPrevented).toBe(true);

    const tracks = root.querySelectorAll('track');
    expect(tracks.length).toBe(1);
    expect(tracks[0].getAttribute('src')).toBe('/api/media/vid-1/subtitles/ext-1');
    expect(root.textContent).toContain('1080p');
    expect(root.textContent).toContain('2h 02m');
    expect(root.textContent).toContain('Áudio: Dublado (POR)');
    expect(root.textContent).toContain('CC: PT-BR (SRT)');

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'c' }));
    fixture.detectChanges();
    expect(root.textContent).toContain('CC: Desativada');
  });

  it('applies user preferred audio/subtitle languages and live subtitle styling classes', async () => {
    const userState = TestBed.inject(UserStateService);
    userState.preferences.set({
      subtitleColor: 'yellow',
      subtitleSize: 'large',
      subtitleBackground: 'opaque',
      preferredAudioLanguage: 'eng',
      preferredSubtitleLanguage: 'off',
      subtitleVerticalPosition: 8,
    });

    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;
    expect(video.classList.contains('cue-color-yellow')).toBe(true);
    expect(video.classList.contains('cue-size-large')).toBe(true);
    expect(video.classList.contains('cue-bg-opaque')).toBe(true);
    expect(root.textContent).toContain('Áudio: Original (ENG)');
    expect(root.textContent).toContain('CC: Desativada');
  });

  it('opens in-player settings drawer, updates subtitle style live, and closes drawer on Escape first', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    const closedSpy = vi.fn();
    fixture.componentInstance.closed.subscribe(closedSpy);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 's' }));
    fixture.detectChanges();
    expect(root.querySelector('.settings-drawer')).toBeTruthy();

    // Enter Legendas submenu
    const subMenuBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find((b) =>
      b.textContent?.includes('Legendas'),
    ) as HTMLButtonElement | undefined;
    expect(subMenuBtn).toBeTruthy();
    subMenuBtn?.click();
    fixture.detectChanges();

    const yellowBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find((b) =>
      b.textContent?.includes('Amarelo'),
    ) as HTMLButtonElement | undefined;
    expect(yellowBtn).toBeTruthy();
    yellowBtn?.click();
    fixture.detectChanges();

    const putReq = httpMock.expectOne('/api/preferences');
    expect(putReq.request.method).toBe('PUT');
    expect(putReq.request.body.subtitleColor).toBe('yellow');
    putReq.flush(putReq.request.body);
    fixture.detectChanges();

    expect(root.querySelector('video')?.classList.contains('cue-color-yellow')).toBe(true);

    // First Escape returns from Legendas submenu to main Ajustes menu
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    expect(root.querySelector('.settings-drawer')).toBeTruthy();
    expect(root.querySelector('.settings-drawer h2')?.textContent).toContain('Ajustes ao vivo');
    expect(closedSpy).not.toHaveBeenCalled();

    // Second Escape closes drawer only, NOT the player
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    expect(root.querySelector('.settings-drawer')).toBeNull();
    expect(closedSpy).not.toHaveBeenCalled();

    // Third Escape closes the player
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(closedSpy).toHaveBeenCalledTimes(1);
  });

  it('accelerates seek on held ArrowRight and commits currentTime once on keyup', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;
    let currentTimeValue = 100;
    const setterSpy = vi.fn((val: number) => {
      currentTimeValue = val;
    });
    Object.defineProperty(video, 'currentTime', {
      get: () => currentTimeValue,
      set: setterSpy,
      configurable: true,
    });
    Object.defineProperty(video, 'duration', { value: 7325, configurable: true });

    let fakeNow = 10_000;
    vi.spyOn(Date, 'now').mockImplementation(() => fakeNow);

    // Initial tap (+10s -> 110)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', repeat: false }));
    fixture.detectChanges();
    expect(currentTimeValue).toBe(110);
    expect(setterSpy).toHaveBeenCalledTimes(1);

    // Hold repeat at +1600ms (step = 30s -> preview 140, NO video.currentTime mutation yet)
    fakeNow += 1600;
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', repeat: true }));
    fixture.detectChanges();
    expect(setterSpy).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.seek-hud')?.textContent).toContain('+40s');
    expect(root.querySelector('.seek-hud')?.textContent).toContain('30s / pulso');

    // Hold repeat at +3600ms (step = 60s -> preview 200, STILL no video.currentTime mutation)
    fakeNow += 2000;
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', repeat: true }));
    fixture.detectChanges();
    expect(setterSpy).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.seek-hud')?.textContent).toContain('+1m 40s');
    expect(root.querySelector('.seek-hud')?.textContent).toContain('60s / pulso');

    // Release commits ONCE to 200 and persists progress
    window.dispatchEvent(new KeyboardEvent('keyup', { key: 'ArrowRight' }));
    fixture.detectChanges();
    expect(setterSpy).toHaveBeenCalledTimes(2);
    expect(currentTimeValue).toBe(200);

    const progressReq = httpMock.expectOne('/api/progress/vid-1');
    expect(progressReq.request.method).toBe('PUT');
    expect(progressReq.request.body.positionSeconds).toBe(200);
    progressReq.flush({
      mediaId: 'vid-1',
      ...progressReq.request.body,
      completed: false,
      updatedAt: '2026-12-12T12:00:00Z',
    });
  });

  it('requests fullscreen with webkit fallback and emits closed on Back key', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    const closedSpy = vi.fn();
    fixture.componentInstance.closed.subscribe(closedSpy);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const container = root.querySelector('.cinema-root') as HTMLElement & {
      webkitRequestFullscreen?: () => void;
    };
    const webkitMock = vi.fn();
    Object.defineProperty(container, 'requestFullscreen', { value: undefined, configurable: true });
    container.webkitRequestFullscreen = webkitMock;

    const fullscreenButton = root.querySelector('.cinema-btn-primary') as HTMLButtonElement;
    fullscreenButton.click();
    expect(webkitMock).toHaveBeenCalledTimes(1);

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(closedSpy).toHaveBeenCalledTimes(1);
  });

  it('handles LG webOS color buttons (Red, Green, Yellow, Blue)', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const container = root.querySelector('.cinema-root') as HTMLElement;
    const fullscreenMock = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(container, 'requestFullscreen', {
      value: fullscreenMock,
      configurable: true,
    });

    // Green (keyCode 404) cycles Dual Audio track
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ColorF1Green', keyCode: 404 }));
    fixture.detectChanges();
    expect(root.textContent).toContain('Áudio: Original (ENG)');

    // Yellow (keyCode 405) cycles subtitle
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ColorF2Yellow', keyCode: 405 }));
    fixture.detectChanges();
    expect(root.textContent).toContain('CC: Desativada');

    // Blue (keyCode 406) triggers fullscreen
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ColorF3Blue', keyCode: 406 }));
    expect(fullscreenMock).toHaveBeenCalledTimes(1);

    // Red (keyCode 403) toggles overlay bar visibility
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'ColorF0Red', keyCode: 403 }));
    fixture.detectChanges();
    expect(root.querySelector('.overlay-bar')?.classList.contains('overlay-hidden')).toBe(true);
  });

  it('preserves selected subtitle and audio across play/pause without re-fetching details', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    const detailsWithoutDefaultSub: MediaDetails = {
      ...sampleDetails,
      subtitles: sampleDetails.subtitles.map((s) => ({ ...s, defaultTrack: false })),
    };
    httpMock.expectOne('/api/media/vid-1').flush(detailsWithoutDefaultSub);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;

    // Enable subtitle and switch audio track
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'c' }));
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'a' }));
    fixture.detectChanges();
    expect(root.textContent).toContain('CC: PT-BR (SRT)');
    expect(root.textContent).toContain('Áudio: Original (ENG)');

    // Dispatch play and pause multiple times
    video.dispatchEvent(new Event('pause'));
    fixture.detectChanges();
    video.dispatchEvent(new Event('play'));
    fixture.detectChanges();
    video.dispatchEvent(new Event('pause'));
    fixture.detectChanges();

    // Must not re-fetch /api/media/vid-1 or reset user selections
    httpMock.expectNone('/api/media/vid-1');
    expect(root.textContent).toContain('CC: PT-BR (SRT)');
    expect(root.textContent).toContain('Áudio: Original (ENG)');
  });

  it('allows fullscreen shortcut while settings drawer is open and keeps overlay hidden after manual hide', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const container = root.querySelector('.cinema-root') as HTMLElement;
    const fullscreenMock = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(container, 'requestFullscreen', {
      value: fullscreenMock,
      configurable: true,
    });

    // Open Ajustes drawer, then press 'f' (fullscreen) -> must trigger fullscreen & close drawer
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 's' }));
    fixture.detectChanges();
    expect(root.querySelector('.settings-drawer')).toBeTruthy();

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'f' }));
    fixture.detectChanges();
    expect(fullscreenMock).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.settings-drawer')).toBeNull();

    // Click Ocultar barra -> immediate post-click pointermove must NOT re-show overlay bar
    const hideBtn = Array.from(
      root.querySelectorAll<HTMLButtonElement>('.overlay-bar button'),
    ).find((btn) => btn.textContent?.includes('Ocultar barra'));
    expect(hideBtn).toBeTruthy();
    hideBtn?.click();
    fixture.detectChanges();
    expect(root.querySelector('.overlay-bar')?.classList.contains('overlay-hidden')).toBe(true);

    container.dispatchEvent(
      new MouseEvent('pointermove', { bubbles: true, clientX: 200, clientY: 50 }),
    );
    fixture.detectChanges();
    expect(root.querySelector('.overlay-bar')?.classList.contains('overlay-hidden')).toBe(true);
  });

  it('protects saved resume position from being overwritten by early timeupdate before seek lands', async () => {
    const userState = TestBed.inject(UserStateService);
    userState.progressById.set({
      'vid-1': {
        mediaId: 'vid-1',
        positionSeconds: 600,
        durationSeconds: 7325,
        audioIndex: 1,
        subtitleId: 'ext-1',
        completed: false,
        updatedAt: '2026-12-12T12:00:00Z',
      },
    });

    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const video = fixture.nativeElement.querySelector('video') as HTMLVideoElement;
    Object.defineProperty(video, 'currentTime', { value: 10, configurable: true, writable: true });
    Object.defineProperty(video, 'duration', { value: 7325, configurable: true });

    // Early timeupdate at 10s while resume target is 600s MUST NOT overwrite saved progress
    video.dispatchEvent(new Event('timeupdate'));
    httpMock.expectNone('/api/progress/vid-1');

    // Once playback reaches 605s (near 600s), saving progress succeeds
    Object.defineProperty(video, 'currentTime', { value: 605, configurable: true, writable: true });
    video.dispatchEvent(new Event('timeupdate'));
    const putReq = httpMock.expectOne('/api/progress/vid-1');
    expect(putReq.request.body.positionSeconds).toBe(605);
    putReq.flush({
      mediaId: 'vid-1',
      ...putReq.request.body,
      completed: false,
      updatedAt: '2026-12-12T12:05:00Z',
    });
  });

  it('navigates Legendas and Áudio submenus, adjusts fine height slider and sync offset', async () => {
    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(sampleDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;
    Object.defineProperty(video, 'currentTime', { value: 120, configurable: true, writable: true });
    Object.defineProperty(video, 'duration', { value: 7325, configurable: true });

    // Open Ajustes drawer -> enter Legendas submenu
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 's' }));
    fixture.detectChanges();

    const subMenuBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find((b) =>
      b.textContent?.includes('Legendas'),
    ) as HTMLButtonElement | undefined;
    subMenuBtn?.click();
    fixture.detectChanges();

    // Fine height slider adjusts height continuously on input and saves on change
    const slider = root.querySelector<HTMLInputElement>('#player-subtitle-height');
    expect(slider).toBeTruthy();
    if (slider) {
      slider.value = '35';
      slider.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(root.querySelector('.range-value')?.textContent).toContain('35%');

      slider.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    }

    const prefReq = httpMock.expectOne('/api/preferences');
    expect(prefReq.request.body.subtitleVerticalPosition).toBe(35);
    prefReq.flush(prefReq.request.body);

    // Press 'h' (+250ms) and click '+1s' (+1000ms -> +1250ms total)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'h' }));
    fixture.detectChanges();
    const prog1 = httpMock.expectOne('/api/progress/vid-1');
    expect(prog1.request.body.subtitleOffsetMs).toBe(250);
    prog1.flush({
      mediaId: 'vid-1',
      ...prog1.request.body,
      completed: false,
      updatedAt: '2026-12-12T12:00:00Z',
    });

    const plus1sBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find(
      (b) => b.textContent?.trim() === '+1s',
    ) as HTMLButtonElement | undefined;
    plus1sBtn?.click();
    fixture.detectChanges();
    const prog2 = httpMock.expectOne('/api/progress/vid-1');
    expect(prog2.request.body.subtitleOffsetMs).toBe(1250);
    prog2.flush({
      mediaId: 'vid-1',
      ...prog2.request.body,
      completed: false,
      updatedAt: '2026-12-12T12:00:01Z',
    });

    expect(root.querySelector('.sync-value')?.textContent).toContain('+1,25s');

    // Go back to main menu -> open Áudio submenu and switch audio track
    const backBtn = root.querySelector('.drawer-back-btn') as HTMLButtonElement | null;
    backBtn?.click();
    fixture.detectChanges();

    const audioMenuBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find((b) =>
      b.textContent?.includes('Áudio'),
    ) as HTMLButtonElement | undefined;
    audioMenuBtn?.click();
    fixture.detectChanges();

    const engTrackBtn = Array.from(root.querySelectorAll('.settings-drawer button')).find((b) =>
      b.textContent?.includes('Original (ENG)'),
    ) as HTMLButtonElement | undefined;
    engTrackBtn?.click();
    fixture.detectChanges();

    const prog3 = httpMock.expectOne('/api/progress/vid-1');
    expect(prog3.request.body.audioIndex).toBe(1);
    prog3.flush({
      mediaId: 'vid-1',
      ...prog3.request.body,
      completed: false,
      updatedAt: '2026-12-12T12:00:02Z',
    });
    expect(root.textContent).toContain('Áudio: Original (ENG)');
  });

  it('mounts only the active subtitle track in DOM and releases video resources on close', async () => {
    const multiSubDetails: MediaDetails = {
      ...sampleDetails,
      subtitles: [
        {
          id: 'emb-0',
          source: 'EMBEDDED',
          streamIndex: 3,
          codec: 'ass',
          language: 'por',
          label: 'PT-BR FULL',
          textBased: true,
          defaultTrack: true,
        },
        {
          id: 'emb-1',
          source: 'EMBEDDED',
          streamIndex: 4,
          codec: 'ass',
          language: 'por',
          label: 'PT-BR FORCE',
          textBased: true,
          defaultTrack: false,
        },
      ],
    };

    const fixture = TestBed.createComponent(CinemaPlayer);
    fixture.componentRef.setInput('media', sampleItem);
    fixture.detectChanges();

    httpMock.expectOne('/api/media/vid-1').flush(multiSubDetails);
    await fixture.whenStable();
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const video = root.querySelector('video') as HTMLVideoElement;
    const loadSpy = vi.fn();
    Object.defineProperty(video, 'load', { value: loadSpy, configurable: true });

    // Only the single active track is mounted (not both tracks simultaneously)
    expect(root.querySelectorAll('track').length).toBe(1);
    expect(root.querySelector('track')?.getAttribute('src')).toBe(
      '/api/media/vid-1/subtitles/emb-0',
    );

    // Cycling to second subtitle replaces the single mounted track
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'c' }));
    fixture.detectChanges();
    expect(root.querySelectorAll('track').length).toBe(1);
    expect(root.querySelector('track')?.getAttribute('src')).toBe(
      '/api/media/vid-1/subtitles/emb-1',
    );

    // Cycling to off unmounts all <track> elements
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'c' }));
    fixture.detectChanges();
    expect(root.querySelectorAll('track').length).toBe(0);

    // Closing player releases video decoder src and calls load()
    video.setAttribute('src', '/api/media/vid-1/stream');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    expect(video.hasAttribute('src')).toBe(false);
    expect(loadSpy).toHaveBeenCalled();
  });
});
