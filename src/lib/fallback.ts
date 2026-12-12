import type {
  ActiveAlertPayload,
  ActiveSnooze,
  AppSettings,
  AudioPlaybackState,
  CitySearchResult,
  LocationConfig,
  PrayerId,
  PrayerMark,
  PrayerNotificationRule,
  SyncStatePayload,
  TrackerEntry,
  TrackerRange,
  UpdateProgress,
  UpdateStatus,
  VoiceCatalogItem
} from '../types/nida';
import type { NidaEvents } from './events';
import { buildDaySchedule, buildMonthSchedule, buildUpcomingOccasions } from './fallbackSchedule';

export interface TrackerUpdate {
  dateIso: string;
  prayerId: PrayerId;
  status: PrayerMark | null;
}

export interface AppEvents extends NidaEvents {
  'snoozes-updated': ActiveSnooze[];
  'tracker-updated': TrackerUpdate;
  'update-status': UpdateStatus;
  'update-progress': UpdateProgress;
  'sync-state': SyncStatePayload;
  navigate: string;
}

export type AppEventName = keyof AppEvents;

type CommandArgs = Record<string, unknown> | undefined;
type Handler<K extends AppEventName> = (payload: AppEvents[K]) => void;
type VoiceSeed = [id: string, name: string, origin: string, kind: VoiceCatalogItem['kind'], bundled: boolean, sizeKb: number];
type CitySeed = [name: string, admin1: string | null, country: string, latitude: number, longitude: number, timezone: string];

const PREVIEW_DURATION_SECONDS = 28;
const DOWNLOAD_STEPS = 5;
const DOWNLOAD_STEP_MS = 120;
const MINUTE_MS = 60000;
const DEFAULT_OCCASION_LIMIT = 10;

const VOICE_SEEDS: VoiceSeed[] = [
  ['makkah_ali_mulla', 'Sheikh Ali Mulla, Masjid al-Haram', 'Makkah', 'regular', true, 481],
  ['makkah_fajr', 'Masjid al-Haram (Fajr)', 'Makkah', 'fajr', true, 439],
  ['madinah_haram', 'Masjid an-Nabawi', 'Madinah', 'regular', true, 464],
  ['madinah_fajr', 'Masjid an-Nabawi (Fajr)', 'Madinah', 'fajr', true, 549],
  ['mishary_alafasy', 'Mishary Rashid Alafasy', 'Kuwait', 'regular', true, 1886],
  ['mishary_fajr', 'Mishary Rashid Alafasy (Fajr)', 'Kuwait', 'fajr', true, 3034],
  ['dua_after_adhan', 'Dua After Adhan', 'Standard', 'dua', true, 476],
  ['nasser_al_qatami', 'Nasser Al-Qatami', 'Riyadh', 'regular', false, 1131],
  ['al_aqsa', 'Masjid al-Aqsa', 'Jerusalem', 'regular', false, 300],
  ['abdul_basit', 'Sheikh Abdul Basit Abdus Samad', 'Cairo', 'regular', true, 478],
  ['abdul_basit_fajr', 'Sheikh Abdul Basit (Fajr)', 'Egypt', 'fajr', false, 3023],
  ['turkey_istanbul', 'Istanbul Style Adhan', 'Turkey', 'regular', false, 352],
  ['kuwait_fajr', 'Kuwait Fajr Adhan', 'Kuwait', 'fajr', true, 414]
];

const CITY_SEEDS: CitySeed[] = [
  ['Makkah', 'Makkah Region', 'Saudi Arabia', 21.4225, 39.8262, 'Asia/Riyadh'],
  ['Madinah', 'Al Madinah Region', 'Saudi Arabia', 24.4672, 39.6111, 'Asia/Riyadh'],
  ['Riyadh', 'Riyadh Region', 'Saudi Arabia', 24.7136, 46.6753, 'Asia/Riyadh'],
  ['Dubai', 'Dubai', 'United Arab Emirates', 25.2048, 55.2708, 'Asia/Dubai'],
  ['Abu Dhabi', 'Abu Dhabi', 'United Arab Emirates', 24.4539, 54.3773, 'Asia/Dubai'],
  ['Doha', null, 'Qatar', 25.2854, 51.531, 'Asia/Qatar'],
  ['Kuwait City', 'Al Asimah', 'Kuwait', 29.3759, 47.9774, 'Asia/Kuwait'],
  ['Cairo', 'Cairo Governorate', 'Egypt', 30.0444, 31.2357, 'Africa/Cairo'],
  ['Istanbul', 'Istanbul', 'Turkey', 41.0082, 28.9784, 'Europe/Istanbul'],
  ['Amman', 'Amman Governorate', 'Jordan', 31.9454, 35.9284, 'Asia/Amman'],
  ['Casablanca', 'Casablanca-Settat', 'Morocco', 33.5731, -7.5898, 'Africa/Casablanca'],
  ['Lagos', 'Lagos State', 'Nigeria', 6.5244, 3.3792, 'Africa/Lagos'],
  ['Karachi', 'Sindh', 'Pakistan', 24.8607, 67.0011, 'Asia/Karachi'],
  ['Dhaka', 'Dhaka Division', 'Bangladesh', 23.8103, 90.4125, 'Asia/Dhaka'],
  ['Jakarta', null, 'Indonesia', -6.2088, 106.8456, 'Asia/Jakarta'],
  ['Kuala Lumpur', null, 'Malaysia', 3.139, 101.6869, 'Asia/Kuala_Lumpur'],
  ['Singapore', null, 'Singapore', 1.3521, 103.8198, 'Asia/Singapore'],
  ['London', 'England', 'United Kingdom', 51.5074, -0.1278, 'Europe/London'],
  ['Paris', 'Ile-de-France', 'France', 48.8566, 2.3522, 'Europe/Paris'],
  ['Berlin', null, 'Germany', 52.52, 13.405, 'Europe/Berlin'],
  ['New York', 'New York', 'United States', 40.7128, -74.006, 'America/New_York'],
  ['Los Angeles', 'California', 'United States', 34.0522, -118.2437, 'America/Los_Angeles'],
  ['Toronto', 'Ontario', 'Canada', 43.6532, -79.3832, 'America/Toronto'],
  ['Ottawa', 'Ontario', 'Canada', 45.4215, -75.6972, 'America/Toronto']
];

const IDLE_AUDIO: AudioPlaybackState = {
  isPlaying: false,
  voiceId: null,
  voiceName: null,
  prayerId: null,
  prayerName: null,
  prayerArabic: null,
  elapsedSeconds: 0,
  durationSeconds: 0,
  isTest: false
};

const CITIES: CitySearchResult[] = CITY_SEEDS.map(([name, admin1, country, latitude, longitude, timezone], index) => ({
  id: index + 1,
  name,
  admin1,
  country,
  latitude,
  longitude,
  timezone
}));

const rule = (
  action: PrayerNotificationRule['action'],
  preReminderMinutes: number,
  iqamahMinutes: number,
  playDuaAfter = false
): PrayerNotificationRule => ({ action, preReminderMinutes, iqamahMinutes, offsetMinutes: 0, playDuaAfter });

export function createDefaultSettings(): AppSettings {
  return {
    onboarded: false,
    location: {
      city: 'Dubai',
      country: 'United Arab Emirates',
      latitude: 25.2048,
      longitude: 55.2708,
      timezone: 'Asia/Dubai'
    },
    method: 'umm_al_qura',
    madhab: 'shafi',
    highLatitudeRule: 'middle_of_the_night',
    theme: 'dark',
    timeFormat: '12h',
    regularVoiceId: 'abdul_basit',
    fajrVoiceId: 'kuwait_fajr',
    duaVoiceId: 'dua_after_adhan',
    playDuaAfterDefault: true,
    volume: 75,
    fadeInSeconds: 3,
    launchAtLogin: true,
    startMinimized: true,
    quietDuringFullscreen: true,
    autoCheckUpdates: true,
    showArabicNames: true,
    notificationsOnly: false,
    rules: {
      fajr: rule('fajr_adhan', 15, 20),
      sunrise: rule('off', 0, 0),
      dhuhr: rule('full_adhan', 10, 15),
      asr: rule('full_adhan', 10, 15),
      maghrib: rule('full_adhan', 10, 10, true),
      isha: rule('full_adhan', 10, 15)
    },
    customVoices: []
  };
}

function createVoices(): VoiceCatalogItem[] {
  return VOICE_SEEDS.map(([id, name, origin, kind, bundled, sizeKb]) => ({
    id,
    name,
    origin,
    kind,
    bundled,
    downloaded: bundled,
    custom: false,
    sizeKb,
    localPath: bundled ? `audio/${id}.mp3` : null
  }));
}

interface FallbackState {
  settings: AppSettings;
  voices: VoiceCatalogItem[];
  muted: Set<PrayerId>;
  audio: AudioPlaybackState;
  audioStartedAt: number;
  audioTimer: ReturnType<typeof setTimeout> | null;
  alertDismissed: boolean;
  customCount: number;
  snoozes: ActiveSnooze[];
  snoozeTimers: Map<string, ReturnType<typeof setTimeout>>;
  snoozeCount: number;
  tracker: Map<string, TrackerEntry>;
  sync: SyncStatePayload;
  pendingOtp: { email: string; code: string } | null;
}

function createState(overrides: Partial<AppSettings> = {}): FallbackState {
  return {
    settings: { ...createDefaultSettings(), ...overrides },
    voices: createVoices(),
    muted: new Set(),
    audio: { ...IDLE_AUDIO },
    audioStartedAt: 0,
    audioTimer: null,
    alertDismissed: false,
    customCount: 0,
    snoozes: [],
    snoozeTimers: new Map(),
    snoozeCount: 0,
    tracker: new Map(),
    sync: {
      signedIn: false,
      user: null,
      rememberedAccount: null,
      status: 'signed_out',
      lastSyncedAtMs: null,
      pendingCount: 0,
      googleAuthPending: false,
      error: null,
      serverUrl: 'https://nida-sync.buhmeed.com'
    },
    pendingOtp: null
  };
}

let state = createState();

const listeners: { [K in AppEventName]: Set<Handler<K>> } = {
  'schedule-updated': new Set(),
  'audio-state': new Set(),
  'alert-triggered': new Set(),
  'settings-updated': new Set(),
  'voice-download-progress': new Set(),
  'snoozes-updated': new Set(),
  'tracker-updated': new Set(),
  'update-status': new Set(),
  'update-progress': new Set(),
  'sync-state': new Set(),
  navigate: new Set()
};

const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
const text = (args: CommandArgs, key: string): string => String(args?.[key] ?? '');

export function emit<K extends AppEventName>(name: K, payload: AppEvents[K]): void {
  (listeners[name] as Set<Handler<K>>).forEach((handler) => handler(payload));
}

function schedule() {
  return buildDaySchedule(state.settings, state.muted);
}

function findVoice(voiceId: string): VoiceCatalogItem {
  const voice = state.voices.find((item) => item.id === voiceId);
  if (!voice) {
    throw `No voice is saved with the id ${voiceId}.`;
  }
  return voice;
}

function currentAudio(): AudioPlaybackState {
  if (!state.audio.isPlaying) {
    return { ...state.audio };
  }
  const elapsed = (Date.now() - state.audioStartedAt) / 1000;
  return { ...state.audio, elapsedSeconds: Math.min(state.audio.durationSeconds, elapsed) };
}

function stopAudio(): AudioPlaybackState {
  if (state.audioTimer !== null) {
    clearTimeout(state.audioTimer);
  }
  state.audioTimer = null;
  state.audio = { ...IDLE_AUDIO };
  emit('audio-state', currentAudio());
  return currentAudio();
}

function startAudio(voice: VoiceCatalogItem, prayerId: PrayerId | null): AudioPlaybackState {
  stopAudio();
  const prayer = prayerId ? schedule().prayers.find((entry) => entry.id === prayerId) : undefined;
  state.audio = {
    isPlaying: true,
    voiceId: voice.id,
    voiceName: voice.name,
    prayerId,
    prayerName: prayer?.name ?? null,
    prayerArabic: prayer?.arabicName ?? null,
    elapsedSeconds: 0,
    durationSeconds: PREVIEW_DURATION_SECONDS,
    isTest: true
  };
  state.audioStartedAt = Date.now();
  state.audioTimer = setTimeout(stopAudio, PREVIEW_DURATION_SECONDS * 1000);
  emit('audio-state', currentAudio());
  return currentAudio();
}

function simulateDownload(voiceId: string): Promise<VoiceCatalogItem> {
  const voice = findVoice(voiceId);
  return new Promise((resolve) => {
    let step = 0;
    const advance = (): void => {
      step += 1;
      emit('voice-download-progress', { voiceId, progress: Math.round((step / DOWNLOAD_STEPS) * 100) });
      if (step < DOWNLOAD_STEPS) {
        setTimeout(advance, DOWNLOAD_STEP_MS);
        return;
      }
      voice.downloaded = true;
      voice.localPath = `voices/${voice.id}.mp3`;
      resolve(clone(voice));
    };
    setTimeout(advance, DOWNLOAD_STEP_MS);
  });
}

function importCustomVoice(args: CommandArgs): VoiceCatalogItem {
  const name = text(args, 'name').trim();
  const sourcePath = text(args, 'sourcePath');
  if (!name || !sourcePath) {
    throw 'A custom voice needs a name and an audio file.';
  }
  state.customCount += 1;
  const voice: VoiceCatalogItem = {
    id: `custom_${state.customCount}`,
    name,
    origin: 'Imported file',
    kind: text(args, 'kind') as VoiceCatalogItem['kind'],
    bundled: false,
    downloaded: true,
    custom: true,
    sizeKb: 0,
    localPath: sourcePath
  };
  state.voices.push(voice);
  state.settings.customVoices.push({ id: voice.id, name, kind: voice.kind, filePath: sourcePath });
  emit('settings-updated', clone(state.settings));
  return clone(voice);
}

function deleteVoice(voiceId: string): VoiceCatalogItem[] {
  const voice = findVoice(voiceId);
  if (voice.bundled) {
    throw 'Bundled voices stay with the app and cannot be deleted.';
  }
  if (voice.custom) {
    state.voices = state.voices.filter((item) => item.id !== voiceId);
    state.settings.customVoices = state.settings.customVoices.filter((item) => item.id !== voiceId);
    emit('settings-updated', clone(state.settings));
  } else {
    voice.downloaded = false;
    voice.localPath = null;
  }
  return clone(state.voices);
}

function searchCities(query: string): CitySearchResult[] {
  const term = query.trim().toLowerCase();
  if (!term) {
    return [];
  }
  return CITIES.filter((city) => `${city.name} ${city.admin1 ?? ''} ${city.country}`.toLowerCase().includes(term));
}

function detectLocation(): LocationConfig {
  const zone = new Intl.DateTimeFormat().resolvedOptions().timeZone;
  const city = CITIES.find((item) => item.timezone === zone) ?? CITIES[0];
  return {
    city: city.name,
    country: city.country,
    latitude: city.latitude,
    longitude: city.longitude,
    timezone: city.timezone
  };
}

function activeAlert(): ActiveAlertPayload | null {
  const next = schedule().nextPrayer;
  if (state.alertDismissed || !next) {
    return null;
  }
  const voiceId = next.id === 'fajr' ? state.settings.fajrVoiceId : state.settings.regularVoiceId;
  return {
    kind: 'prayer',
    prayerId: next.id,
    prayerName: next.name,
    prayerArabic: next.arabicName,
    timeLabel: next.formattedTime,
    voiceName: state.voices.find((voice) => voice.id === voiceId)?.name ?? null,
    message: `It is time for ${next.name} in ${state.settings.location.city}.`,
    isPlayingAudio: state.audio.isPlaying
  };
}

function toggleMute(prayerId: PrayerId) {
  if (state.muted.has(prayerId)) {
    state.muted.delete(prayerId);
  } else {
    state.muted.add(prayerId);
  }
  const next = schedule();
  emit('schedule-updated', next);
  return next;
}

function saveSettings(settings: AppSettings): AppSettings {
  state.settings = clone(settings);
  emit('settings-updated', clone(state.settings));
  emit('schedule-updated', schedule());
  return clone(state.settings);
}

function dismissAlert(): void {
  state.alertDismissed = true;
}

function removeSnooze(id: string): ActiveSnooze[] {
  const timer = state.snoozeTimers.get(id);
  if (timer !== undefined) {
    clearTimeout(timer);
  }
  state.snoozeTimers.delete(id);
  state.snoozes = state.snoozes.filter((snooze) => snooze.id !== id);
  emit('snoozes-updated', clone(state.snoozes));
  return clone(state.snoozes);
}

function snoozeAlert(minutes: number): void {
  const prayer = schedule().nextPrayer;
  dismissAlert();
  if (!prayer || !(minutes > 0)) {
    return;
  }
  state.snoozeCount += 1;
  const id = `snooze_${state.snoozeCount}`;
  state.snoozes.push({
    id,
    prayerId: prayer.id,
    prayerName: prayer.name,
    prayerArabic: prayer.arabicName,
    kind: 'prayer',
    dueAtMs: Date.now() + minutes * MINUTE_MS
  });
  state.snoozeTimers.set(
    id,
    setTimeout(() => removeSnooze(id), minutes * MINUTE_MS)
  );
  emit('snoozes-updated', clone(state.snoozes));
}

function trackerRange(from: string, to: string): TrackerRange {
  const entries = [...state.tracker.values()]
    .filter((entry) => entry.dateIso >= from && entry.dateIso <= to)
    .sort((first, second) => first.dateIso.localeCompare(second.dateIso));
  return { from, to, entries: clone(entries) };
}

function setPrayerMark(dateIso: string, prayerId: PrayerId, status: PrayerMark | null): TrackerEntry | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateIso)) {
    throw 'The tracker needs a date in the form YYYY-MM-DD.';
  }
  const key = `${dateIso}|${prayerId}`;
  const entry: TrackerEntry | null = status ? { dateIso, prayerId, status } : null;
  if (entry) {
    state.tracker.set(key, entry);
  } else {
    state.tracker.delete(key);
  }
  emit('tracker-updated', { dateIso, prayerId, status });
  return entry ? { ...entry } : null;
}

function openExternalUrl(url: string): void {
  if (!/^https?:/i.test(url)) {
    throw 'Nida only opens web links that start with http or https.';
  }
  window.open(url, '_blank', 'noopener');
}

function emitSync(): SyncStatePayload {
  const snapshot = clone(state.sync);
  emit('sync-state', snapshot);
  return snapshot;
}

function startEmailSignIn(emailRaw: string) {
  const email = emailRaw.trim().toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    throw 'Enter a valid email address.';
  }
  state.pendingOtp = { email, code: '123456' };
  return { ok: true, expiresInSeconds: 600, devCode: '123456' };
}

function verifyEmailSignIn(emailRaw: string, codeRaw: string): SyncStatePayload {
  const email = emailRaw.trim().toLowerCase();
  const code = codeRaw.replace(/\s+/g, '');
  if (!state.pendingOtp || state.pendingOtp.email !== email || state.pendingOtp.code !== code) {
    throw 'That 6-digit code does not match. Check your email and try again.';
  }
  state.pendingOtp = null;
  state.sync = {
    ...state.sync,
    signedIn: true,
    user: { id: 'fallback-user', email, name: null, provider: 'email' },
    rememberedAccount: { email, name: null, provider: 'email' },
    status: 'live',
    lastSyncedAtMs: Date.now(),
    pendingCount: 0,
    googleAuthPending: false,
    error: null
  };
  return emitSync();
}

function startGoogleSignIn(): SyncStatePayload {
  state.sync = { ...state.sync, googleAuthPending: true, error: null };
  return emitSync();
}

function cancelGoogleSignIn(): SyncStatePayload {
  state.sync = { ...state.sync, googleAuthPending: false };
  return emitSync();
}

function syncNow(): SyncStatePayload {
  if (state.sync.signedIn) {
    state.sync = { ...state.sync, status: 'live', lastSyncedAtMs: Date.now(), pendingCount: 0, error: null };
  }
  return emitSync();
}

function signOut(): SyncStatePayload {
  const prev = state.sync.user;
  state.sync = {
    ...state.sync,
    signedIn: false,
    user: null,
    rememberedAccount: prev
      ? { email: prev.email, name: prev.name, provider: prev.provider }
      : state.sync.rememberedAccount,
    status: 'signed_out',
    pendingCount: 0,
    googleAuthPending: false,
    error: null
  };
  return emitSync();
}

function forgetRememberedAccount(): SyncStatePayload {
  state.sync = { ...state.sync, rememberedAccount: null };
  return emitSync();
}

function deleteSyncAccount(): SyncStatePayload {
  state.sync = {
    ...state.sync,
    signedIn: false,
    user: null,
    rememberedAccount: null,
    status: 'signed_out',
    lastSyncedAtMs: null,
    pendingCount: 0,
    googleAuthPending: false,
    error: null
  };
  return emitSync();
}

const UP_TO_DATE: UpdateStatus = {
  available: false,
  currentVersion: '0.2.5',
  latestVersion: '0.2.5',
  notes: null,
  releaseUrl: 'https://github.com/Ahmadelmacho/nida/releases/latest',
  downloadUrl: null,
  publishedAt: null,
  assetSizeBytes: null,
  canAutoInstall: false
};

const handlers: Record<string, (args: CommandArgs) => unknown> = {
  get_settings: () => clone(state.settings),
  save_settings: (args) => saveSettings(args?.settings as AppSettings),
  get_today_schedule: () => schedule(),
  get_month_schedule: (args) => buildMonthSchedule(state.settings, Number(args?.year), Number(args?.month)),
  search_cities: (args) => searchCities(text(args, 'query')),
  detect_location: () => detectLocation(),
  list_voices: () => clone(state.voices),
  download_voice: (args) => simulateDownload(text(args, 'voiceId')),
  import_custom_voice: (args) => importCustomVoice(args),
  delete_voice: (args) => deleteVoice(text(args, 'voiceId')),
  play_voice_preview: (args) => startAudio(findVoice(text(args, 'voiceId')), null),
  test_adhan: (args) => {
    const prayerId = text(args, 'prayerId') as PrayerId;
    const voiceId = prayerId === 'fajr' ? state.settings.fajrVoiceId : state.settings.regularVoiceId;
    return startAudio(findVoice(voiceId), prayerId);
  },
  stop_audio: () => stopAudio(),
  get_audio_state: () => currentAudio(),
  toggle_mute_prayer: (args) => toggleMute(text(args, 'prayerId') as PrayerId),
  snooze_alert: (args) => snoozeAlert(Number(args?.minutes)),
  dismiss_alert: () => dismissAlert(),
  resize_alert_window: () => undefined,
  get_active_alert: () => activeAlert(),
  open_main_window: () => undefined,
  hide_tray_window: () => undefined,
  check_for_updates: () => ({ ...UP_TO_DATE }),
  install_update: () => ({ mode: 'restart_required' }),
  restart_app: () => undefined,
  quit_app: () => undefined,
  list_snoozes: () => clone(state.snoozes),
  cancel_snooze: (args) => removeSnooze(text(args, 'id')),
  get_tracker_range: (args) => trackerRange(text(args, 'from'), text(args, 'to')),
  set_prayer_mark: (args) =>
    setPrayerMark(text(args, 'dateIso'), text(args, 'prayerId') as PrayerId, (args?.status ?? null) as PrayerMark | null),
  get_upcoming_occasions: (args) =>
    buildUpcomingOccasions(state.settings, Number(args?.limit ?? DEFAULT_OCCASION_LIMIT)),
  send_test_notification: () => undefined,
  open_external_url: (args) => openExternalUrl(text(args, 'url')),
  set_window_zoom: () => undefined,
  get_sync_state: () => clone(state.sync),
  start_email_sign_in: (args) => startEmailSignIn(text(args, 'email')),
  verify_email_sign_in: (args) => verifyEmailSignIn(text(args, 'email'), text(args, 'code')),
  start_google_sign_in: () => startGoogleSignIn(),
  cancel_google_sign_in: () => cancelGoogleSignIn(),
  sync_now: () => syncNow(),
  sign_out: () => signOut(),
  forget_remembered_account: () => forgetRememberedAccount(),
  delete_sync_account: () => deleteSyncAccount()
};

export function runFallbackCommand<T>(command: string, args?: Record<string, unknown>): Promise<T> {
  const handler = handlers[command];
  if (!handler) {
    return Promise.reject(`Nida has no command named ${command}.`);
  }
  try {
    return Promise.resolve(handler(args) as T);
  } catch (error) {
    return Promise.reject(error);
  }
}

export function subscribeFallback<K extends AppEventName>(name: K, handler: Handler<K>): () => void {
  const handlersForEvent = listeners[name] as Set<Handler<K>>;
  handlersForEvent.add(handler);
  return () => {
    handlersForEvent.delete(handler);
  };
}

export function resetFallback(overrides: Partial<AppSettings> = {}): void {
  if (state.audioTimer !== null) {
    clearTimeout(state.audioTimer);
  }
  state.snoozeTimers.forEach((timer) => clearTimeout(timer));
  state = createState(overrides);
}
