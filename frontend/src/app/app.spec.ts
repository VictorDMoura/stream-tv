import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { vi } from 'vitest';
import { App } from './app';
import { MediaDetails, MediaItem } from './media/media.models';

describe('App', () => {
  let httpMock: HttpTestingController;

  const sampleMedia: MediaItem[] = [
    {
      id: 'abc123',
      title: 'Interstellar Demo',
      fileName: 'Interstellar_Demo.mp4',
      contentType: 'video/mp4',
      sizeBytes: 2_097_152,
      extension: 'mp4',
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

  it('loads and renders the media catalog', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();

    const req = httpMock.expectOne('/api/media');
    expect(req.request.method).toBe('GET');
    req.flush(sampleMedia);

    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.media-title')?.textContent).toContain('Interstellar Demo');
    expect(compiled.querySelector('.media-size')?.textContent).toContain('2.00 MB');
  });

  it('opens cinema player with stream URL and closes on remote Back key', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    httpMock.expectOne('/api/media').flush(sampleMedia);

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
});
