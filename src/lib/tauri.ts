import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { open, save } from '@tauri-apps/plugin-dialog';
import type {
  ActiveAlertPayload,
  ActiveSnooze,
  AppSettings,
  AudioPlaybackState,
  CitySearchResult,
  DaySchedule,
  EmailStartResponse,
  InstallOutcome,
  IslamicOccasion,
  LocationConfig,
  MonthSchedule,
  PrayerId,
  PrayerMark,
  SyncStatePayload,
  TrackerEntry,
  TrackerRange,
  UpdateProgress,
  UpdateStatus,
  VoiceCatalogItem
} from '../types/nida';
import { runFallbackCommand, subscribeFallback } from './fallback';
import type { AppEventName, AppEvents, TrackerUpdate } from './fallback';

export const isTauri = (): boolean => typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window;

const OBJECT_URL_LIFETIME_MS = 1000;

const DEFAULT_OCCASION_LIMIT = 10;

const eventChannel = (name: AppEventName): string => ['nida:', '', name].join('/');

function call<T>(command: string, args?: Record<string, unknown>): Promise<T> {
  return isTauri() ? invoke<T>(command, args) : runFallbackCommand<T>(command, args);
}

export const nida = {
  getSettings: () => call<AppSettings>('get_settings'),
  saveSettings: (settings: AppSettings) => call<AppSettings>('save_settings', { settings }),
  getTodaySchedule: () => call<DaySchedule>('get_today_schedule'),
  getMonthSchedule: (year: number, month: number) => call<MonthSchedule>('get_month_schedule', { year, month }),
  searchCities: (query: string) => call<CitySearchResult[]>('search_cities', { query }),
  detectLocation: () => call<LocationConfig>('detect_location'),
  listVoices: () => call<VoiceCatalogItem[]>('list_voices'),
  downloadVoice: (voiceId: string) => call<VoiceCatalogItem>('download_voice', { voiceId }),
  importCustomVoice: (name: string, kind: VoiceCatalogItem['kind'], sourcePath: string) =>
    call<VoiceCatalogItem>('import_custom_voice', { name, kind, sourcePath }),
  deleteVoice: (voiceId: string) => call<VoiceCatalogItem[]>('delete_voice', { voiceId }),
  playVoicePreview: (voiceId: string) => call<AudioPlaybackState>('play_voice_preview', { voiceId }),
  testAdhan: (prayerId: PrayerId) => call<AudioPlaybackState>('test_adhan', { prayerId }),
  stopAudio: () => call<AudioPlaybackState>('stop_audio'),
  getAudioState: () => call<AudioPlaybackState>('get_audio_state'),
  toggleMutePrayer: (prayerId: PrayerId) => call<DaySchedule>('toggle_mute_prayer', { prayerId }),
  snoozeAlert: (minutes: number) => call<void>('snooze_alert', { minutes }),
  dismissAlert: () => call<void>('dismiss_alert'),
  resizeAlertWindow: (height: number) => call<void>('resize_alert_window', { height }),
  getActiveAlert: () => call<ActiveAlertPayload | null>('get_active_alert'),
  openMainWindow: () => call<void>('open_main_window'),
  hideTrayWindow: () => call<void>('hide_tray_window'),
  checkForUpdates: () => call<UpdateStatus>('check_for_updates'),
  installUpdate: () => call<InstallOutcome>('install_update'),
  restartApp: () => call<void>('restart_app'),
  quitApp: () => call<void>('quit_app'),
  listSnoozes: () => call<ActiveSnooze[]>('list_snoozes'),
  cancelSnooze: (id: string) => call<ActiveSnooze[]>('cancel_snooze', { id }),
  getTrackerRange: (from: string, to: string) => call<TrackerRange>('get_tracker_range', { from, to }),
  setPrayerMark: (dateIso: string, prayerId: PrayerId, status: PrayerMark | null) =>
    call<TrackerEntry | null>('set_prayer_mark', { dateIso, prayerId, status }),
  getUpcomingOccasions: (limit: number = DEFAULT_OCCASION_LIMIT) =>
    call<IslamicOccasion[]>('get_upcoming_occasions', { limit }),
  sendTestNotification: () => call<void>('send_test_notification'),
  openExternalUrl: (url: string) => call<void>('open_external_url', { url }),
  setWindowZoom: (factor: number) => call<void>('set_window_zoom', { factor }),
  getSyncState: () => call<SyncStatePayload>('get_sync_state'),
  startEmailSignIn: (email: string) => call<EmailStartResponse>('start_email_sign_in', { email }),
  verifyEmailSignIn: (email: string, code: string) =>
    call<SyncStatePayload>('verify_email_sign_in', { email, code }),
  startGoogleSignIn: () => call<SyncStatePayload>('start_google_sign_in'),
  cancelGoogleSignIn: () => call<SyncStatePayload>('cancel_google_sign_in'),
  syncNow: () => call<SyncStatePayload>('sync_now'),
  signOut: () => call<SyncStatePayload>('sign_out'),
  forgetRememberedAccount: () => call<SyncStatePayload>('forget_remembered_account'),
  deleteSyncAccount: () => call<SyncStatePayload>('delete_sync_account')
};

export const openExternalUrl = (url: string): Promise<void> => nida.openExternalUrl(url);

export function onNidaEvent<K extends AppEventName>(
  name: K,
  handler: (payload: AppEvents[K]) => void
): () => void {
  if (!isTauri()) {
    return subscribeFallback(name, handler);
  }
  let active = true;
  let stopListening: (() => void) | null = null;
  listen<AppEvents[K]>(eventChannel(name), (event) => {
    if (active) {
      handler(event.payload);
    }
  })
    .then((stop) => {
      if (active) {
        stopListening = stop;
      } else {
        stop();
      }
    })
    .catch(() => undefined);
  return () => {
    active = false;
    stopListening?.();
  };
}

export const onSnoozesUpdated = (cb: (items: ActiveSnooze[]) => void): (() => void) =>
  onNidaEvent('snoozes-updated', cb);

export const onTrackerUpdated = (cb: (entry: TrackerUpdate) => void): (() => void) =>
  onNidaEvent('tracker-updated', cb);

export const onUpdateStatus = (cb: (status: UpdateStatus) => void): (() => void) =>
  onNidaEvent('update-status', cb);

export const onUpdateProgress = (cb: (progress: UpdateProgress) => void): (() => void) =>
  onNidaEvent('update-progress', cb);

export const onSyncState = (cb: (state: SyncStatePayload) => void): (() => void) =>
  onNidaEvent('sync-state', cb);

export const onNavigate = (cb: (target: string) => void): (() => void) => onNidaEvent('navigate', cb);

function withWindow(action: (current: ReturnType<typeof getCurrentWindow>) => Promise<void>): void {
  if (isTauri()) {
    action(getCurrentWindow()).catch(() => undefined);
  }
}

export const windowControls = {
  minimize: () => withWindow((current) => current.minimize()),
  toggleMaximize: () => withWindow((current) => current.toggleMaximize()),
  closeToTray: () => withWindow((current) => current.close())
};

export async function pickAudioFile(): Promise<string | null> {
  if (!isTauri()) {
    return null;
  }
  const selected = await open({
    multiple: false,
    directory: false,
    filters: [{ name: 'Audio', extensions: ['mp3', 'wav', 'ogg', 'flac'] }]
  });
  return typeof selected === 'string' ? selected : null;
}

export async function saveCsvFile(defaultName: string, content: string): Promise<boolean> {
  if (!isTauri()) {
    const url = URL.createObjectURL(new Blob([content], { type: 'text/csv;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = defaultName;
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), OBJECT_URL_LIFETIME_MS);
    return true;
  }
  const path = await save({ defaultPath: defaultName, filters: [{ name: 'CSV', extensions: ['csv'] }] });
  if (path === null) {
    return false;
  }
  await invoke<void>('save_csv_file', { path, content });
  return true;
}
