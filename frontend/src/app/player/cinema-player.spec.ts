import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { MediaDetails, MediaItem } from '../media/media.models';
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
});
