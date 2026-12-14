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

    // Fine height slider adjusts preview immediately on input and persists on change
    const slider = root.querySelector<HTMLInputElement>('#settings-subtitle-height');
    expect(slider).toBeTruthy();
    if (slider) {
      slider.value = '42';
      slider.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect((root.querySelector('.preview-caption-box') as HTMLElement).style.bottom).toBe('42%');

      slider.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    }

    const posReq = httpMock.expectOne('/api/preferences');
    expect(posReq.request.body.subtitleVerticalPosition).toBe(42);
    posReq.flush(posReq.request.body);
    fixture.detectChanges();

    // Switch to Áudio submenu and select preferred audio language
    const audioTab = Array.from(root.querySelectorAll<HTMLButtonElement>('[role="tab"]')).find(
      (btn) => btn.textContent?.includes('Áudio'),
    );
    expect(audioTab).toBeTruthy();
    audioTab?.click();
    fixture.detectChanges();

    const engBtn = Array.from(root.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Inglês',
    );
    engBtn?.click();
    fixture.detectChanges();

    const audioReq = httpMock.expectOne('/api/preferences');
    expect(audioReq.request.body.preferredAudioLanguage).toBe('eng');
    audioReq.flush(audioReq.request.body);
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
