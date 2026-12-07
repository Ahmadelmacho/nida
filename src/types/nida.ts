export type PrayerId = 'fajr' | 'sunrise' | 'dhuhr' | 'asr' | 'maghrib' | 'isha';

export type CalculationMethodId =
  | 'umm_al_qura'
  | 'muslim_world_league'
  | 'north_america'
  | 'egyptian'
  | 'karachi'
  | 'dubai'
  | 'qatar'
  | 'kuwait'
  | 'singapore'
  | 'turkey'
  | 'tehran'
  | 'moonsighting';

export type MadhabId = 'shafi' | 'hanafi';

export type HighLatitudeRuleId = 'middle_of_the_night' | 'seventh_of_the_night' | 'twilight_angle';

export type PrayerAlertAction =
  | 'full_adhan'
  | 'fajr_adhan'
  | 'short_takbeer'
  | 'chime'
  | 'toast_only'
  | 'off';

export type ThemeMode = 'dark' | 'light' | 'system';

export type TimeFormat = '12h' | '24h';

export interface LocationConfig {
  city: string;
  country: string;
  latitude: number;
  longitude: number;
  timezone: string;
}

export interface PrayerNotificationRule {
  action: PrayerAlertAction;
  preReminderMinutes: number;
  iqamahMinutes: number;
  offsetMinutes: number;
  playDuaAfter: boolean;
}

export interface CustomVoice {
  id: string;
  name: string;
  kind: 'regular' | 'fajr' | 'dua';
  filePath: string;
}

export interface AppSettings {
  onboarded: boolean;
  location: LocationConfig;
  method: CalculationMethodId;
  madhab: MadhabId;
  highLatitudeRule: HighLatitudeRuleId;
  theme: ThemeMode;
  timeFormat: TimeFormat;
  regularVoiceId: string;
  fajrVoiceId: string;
  duaVoiceId: string;
  playDuaAfterDefault: boolean;
  volume: number;
  fadeInSeconds: number;
  launchAtLogin: boolean;
  startMinimized: boolean;
  quietDuringFullscreen: boolean;
  autoCheckUpdates: boolean;
  showArabicNames: boolean;
  notificationsOnly: boolean;
  rules: Record<PrayerId, PrayerNotificationRule>;
  customVoices: CustomVoice[];
}

export interface PrayerEntry {
  id: PrayerId;
  name: string;
  arabicName: string;
  timestampMs: number;
  minutesFromMidnight: number;
  formattedTime: string;
  isPast: boolean;
  isNext: boolean;
  isMuted: boolean;
}

export interface SolarPoint {
  minutes: number;
  altitudeDeg: number;
}

export interface DaySchedule {
  dateIso: string;
  gregorianLabel: string;
  hijriLabel: string;
  hijriArabic: string;
  qiblaDegrees: number;
  qiblaCompass: string;
  nowMinutes: number;
  prayers: PrayerEntry[];
  nextPrayer: PrayerEntry | null;
  secondsToNext: number;
  solarCurve: SolarPoint[];
}

export interface MonthDayRow {
  dateIso: string;
  dayNumber: number;
  weekdayShort: string;
  hijriShort: string;
  fajr: string;
  sunrise: string;
  dhuhr: string;
  asr: string;
  maghrib: string;
  isha: string;
  isToday: boolean;
  occasion: string | null;
}

export interface MonthSchedule {
  year: number;
  month: number;
  monthLabel: string;
  hijriSpan: string;
  days: MonthDayRow[];
}

export interface VoiceCatalogItem {
  id: string;
  name: string;
  origin: string;
  kind: 'regular' | 'fajr' | 'dua';
  bundled: boolean;
  downloaded: boolean;
  custom: boolean;
  sizeKb: number;
  localPath: string | null;
}

export interface AudioPlaybackState {
  isPlaying: boolean;
  voiceId: string | null;
  voiceName: string | null;
  prayerId: PrayerId | null;
  prayerName: string | null;
  prayerArabic: string | null;
  elapsedSeconds: number;
  durationSeconds: number;
  isTest: boolean;
}

export interface ActiveAlertPayload {
  kind: 'prayer' | 'pre_reminder' | 'iqamah';
  prayerId: PrayerId;
  prayerName: string;
  prayerArabic: string;
  timeLabel: string;
  voiceName: string | null;
  message: string;
  isPlayingAudio: boolean;
}

export interface CitySearchResult {
  id: number;
  name: string;
  admin1: string | null;
  country: string;
  latitude: number;
  longitude: number;
  timezone: string;
}

export interface UpdateStatus {
  available: boolean;
  currentVersion: string;
  latestVersion: string | null;
  notes: string | null;
  releaseUrl?: string | null;
  downloadUrl?: string | null;
  publishedAt?: string | null;
  assetSizeBytes?: number | null;
  canAutoInstall?: boolean;
}

export interface UpdateProgress {
  phase: 'downloading' | 'installing' | 'ready' | 'launched' | string;
  downloadedBytes: number;
  totalBytes: number | null;
  percent: number | null;
}

export interface InstallOutcome {
  mode: 'restart_required' | 'installer_launched' | string;
}

export interface ActiveSnooze {
  id: string;
  prayerId: PrayerId;
  prayerName: string;
  prayerArabic: string;
  kind: 'prayer' | 'pre_reminder' | 'iqamah';
  dueAtMs: number;
}

export type PrayerMark = 'on_time' | 'late' | 'missed';

export interface TrackerEntry {
  dateIso: string;
  prayerId: PrayerId;
  status: PrayerMark;
}

export interface TrackerRange {
  from: string;
  to: string;
  entries: TrackerEntry[];
}

export interface IslamicOccasion {
  id: string;
  name: string;
  arabicName: string;
  hijriMonth: number;
  hijriDay: number;
  hijriLabel: string;
  gregorianIso: string;
  gregorianLabel: string;
  daysUntil: number;
  isToday: boolean;
  note: string;
}

export type SyncConnectionStatus = 'signed_out' | 'connecting' | 'live' | 'syncing' | 'offline' | 'error';

export interface SyncAccount {
  id: string;
  email: string;
  name: string | null;
  provider: 'email' | 'google' | string;
}

export interface RememberedAccount {
  email: string;
  name: string | null;
  provider: 'email' | 'google' | string;
}

export interface SyncStatePayload {
  signedIn: boolean;
  user: SyncAccount | null;
  rememberedAccount: RememberedAccount | null;
  status: SyncConnectionStatus;
  lastSyncedAtMs: number | null;
  pendingCount: number;
  googleAuthPending: boolean;
  error: string | null;
  serverUrl: string;
}

export interface EmailStartResponse {
  ok: boolean;
  expiresInSeconds: number;
  devCode?: string | null;
}
