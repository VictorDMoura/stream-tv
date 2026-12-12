export interface MediaItem {
  id: string;
  title: string;
  fileName: string;
  folder: string;
  contentType: string;
  sizeBytes: number;
  extension: string;
  lastModified: string;
}

export interface AudioTrack {
  streamIndex: number;
  audioIndex: number;
  codec: string | null;
  language: string | null;
  title: string | null;
  channels: number | null;
  defaultTrack: boolean;
}

export type SubtitleSource = 'EMBEDDED' | 'EXTERNAL';

export interface SubtitleTrack {
  id: string;
  source: SubtitleSource;
  streamIndex: number | null;
  codec: string | null;
  language: string | null;
  label: string;
  textBased: boolean;
  defaultTrack: boolean;
}

export interface MediaDetails extends MediaItem {
  durationSeconds: number | null;
  width: number | null;
  height: number | null;
  videoCodec: string | null;
  pixelFormat: string | null;
  audioTracks: AudioTrack[];
  subtitles: SubtitleTrack[];
}
