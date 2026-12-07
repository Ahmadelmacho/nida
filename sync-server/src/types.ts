export interface Env {
  DB: D1Database;
  USER_SYNC: DurableObjectNamespace;
  JWT_SECRET: string;
  GOOGLE_CLIENT_ID?: string;
  GOOGLE_CLIENT_SECRET?: string;
  RESEND_API_KEY?: string;
  BREVO_API_KEY?: string;
  EMAIL_FROM?: string;
  APP_NAME?: string;
  DEV_MODE?: string;
}

export type AuthProvider = 'email' | 'google';
export type PrayerId = 'fajr' | 'dhuhr' | 'asr' | 'maghrib' | 'isha';
export type PrayerMark = 'on_time' | 'late' | 'missed';
export type PrefSection = 'location' | 'calculation' | 'display' | 'voices' | 'rules';

export const VALID_PRAYER_IDS: ReadonlySet<string> = new Set([
  'fajr',
  'dhuhr',
  'asr',
  'maghrib',
  'isha'
]);

export const VALID_MARKS: ReadonlySet<string> = new Set(['on_time', 'late', 'missed']);

export const VALID_PREF_SECTIONS: ReadonlySet<string> = new Set([
  'location',
  'calculation',
  'display',
  'voices',
  'rules'
]);

export interface UserProfile {
  id: string;
  email: string;
  name: string | null;
  provider: AuthProvider;
}

export interface TrackerSyncItem {
  dateIso: string;
  prayerId: PrayerId;
  status: PrayerMark | null;
  updatedAtMs: number;
}

export interface PrefSyncItem {
  value: unknown;
  updatedAtMs: number;
}

export type PrefSyncMap = Partial<Record<PrefSection, PrefSyncItem>>;

export interface SyncPushPayload {
  clientId?: string;
  tracker?: TrackerSyncItem[];
  prefs?: PrefSyncMap;
}

export interface SyncSnapshotPayload {
  serverTimeMs: number;
  tracker: TrackerSyncItem[];
  prefs: PrefSyncMap;
}

export interface AccessTokenClaims {
  sub: string;
  email: string;
  sid: string;
  prv: AuthProvider;
  iat: number;
  exp: number;
}

export interface SessionInfo {
  id: string;
  deviceName: string;
  platform: string;
  provider: AuthProvider;
  lastSeenAtMs: number;
  current: boolean;
}
