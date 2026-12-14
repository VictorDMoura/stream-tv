import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MediaItem } from '../media/media.models';
import { SettingsView } from './settings-view';

describe('SettingsView', () => {
  let httpMock: HttpTestingController;

  const sampleItems: MediaItem[] = [
    {
      id: 'movie-1',
      title: 'Apocalypto 2006 1080p',
      fileName: 'Apocalypto.mkv',
      folder: '',
      contentType: 'video/x-matroska',
      sizeBytes: 1_000_000,
      extension: 'mkv',
      lastModified: '2026-12-12T10:00:00Z',
    },
    {
      id: 'movie-2',
      title: 'Interstellar 2014 1080p',
      fileName: 'Interstellar.mp4',
      folder: '',
      contentType: 'video/mp4',
      sizeBytes: 2_000_000,
      extension: 'mp4',
      lastModified: '2026-12-12T10:00:00Z',
    },
  ];

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SettingsView],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('renders live movie frame preview, cycles sample scene, and updates subtitle preview classes', () => {
    const fixture = TestBed.createComponent(SettingsView);
    fixture.componentRef.setInput('items', sampleItems);
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const img = root.querySelector<HTMLImageElement>('.preview-frame');
    expect(img?.getAttribute('src')).toBe('/api/media/movie-1/preview-frame');

    const cycleBtn = Array.from(root.querySelectorAll('button')).find((b) =>
      b.textContent?.includes('Trocar cena'),
    );
    expect(cycleBtn).toBeTruthy();
    cycleBtn?.click();
    fixture.detectChanges();

    expect(root.querySelector<HTMLImageElement>('.preview-frame')?.getAttribute('src')).toBe(
      '/api/media/movie-2/preview-frame',
    );

    const yellowBtn = Array.from(root.querySelectorAll('button')).find((b) =>
      b.textContent?.includes('Amarelo'),
    );
    yellowBtn?.click();
    fixture.detectChanges();

    const putReq = httpMock.expectOne('/api/preferences');
    expect(putReq.request.method).toBe('PUT');
    expect(putReq.request.body.subtitleColor).toBe('yellow');
    putReq.flush(putReq.request.body);
    fixture.detectChanges();

    const sampleLine = root.querySelector('.subtitle-sample-line');
    expect(sampleLine?.classList.contains('cue-color-yellow')).toBe(true);
    expect(root.querySelector('.save-badge')?.textContent).toContain('Preferências salvas');

    const topBtn = Array.from(root.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Topo',
    );
    topBtn?.click();
    fixture.detectChanges();

    const posReq = httpMock.expectOne('/api/preferences');
    expect(posReq.request.body.subtitlePosition).toBe('top');
    posReq.flush(posReq.request.body);
    fixture.detectChanges();
    expect(root.querySelector('.preview-caption-box')?.classList.contains('preview-pos-top')).toBe(
      true,
    );
  });

  it('falls back cleanly when preview frame image fails to load', () => {
    const fixture = TestBed.createComponent(SettingsView);
    fixture.componentRef.setInput('items', sampleItems);
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    const img = root.querySelector<HTMLImageElement>('.preview-frame');
    expect(img).toBeTruthy();
    img?.dispatchEvent(new Event('error'));
    fixture.detectChanges();

    expect(root.querySelector('.preview-frame')).toBeNull();
    expect(root.querySelector('.preview-fallback')).toBeTruthy();
  });
});
