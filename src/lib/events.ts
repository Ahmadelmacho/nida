import type {
  ActiveAlertPayload,
  AppSettings,
  AudioPlaybackState,
  DaySchedule
} from '../types/nida';

export interface VoiceDownloadProgress {
  voiceId: string;
  progress: number;
}

export interface NidaEvents {
  'schedule-updated': DaySchedule;
  'audio-state': AudioPlaybackState;
  'alert-triggered': ActiveAlertPayload;
  'settings-updated': AppSettings;
  'voice-download-progress': VoiceDownloadProgress;
}

export type NidaEventName = keyof NidaEvents;
