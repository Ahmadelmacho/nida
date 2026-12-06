import type {
  CalculationMethodId,
  HighLatitudeRuleId,
  MadhabId,
  PrayerAlertAction,
  PrayerId,
  TimeFormat,
  VoiceCatalogItem
} from '../types/nida';

export const PRAYER_IDS: PrayerId[] = ['fajr', 'sunrise', 'dhuhr', 'asr', 'maghrib', 'isha'];

export const PRAYER_NAMES: Record<PrayerId, { name: string; arabic: string }> = {
  fajr: { name: 'Fajr', arabic: 'الفجر' },
  sunrise: { name: 'Sunrise', arabic: 'الشروق' },
  dhuhr: { name: 'Dhuhr', arabic: 'الظهر' },
  asr: { name: 'Asr', arabic: 'العصر' },
  maghrib: { name: 'Maghrib', arabic: 'المغرب' },
  isha: { name: 'Isha', arabic: 'العشاء' }
};

export const METHOD_LABELS: Record<CalculationMethodId, string> = {
  umm_al_qura: 'Umm al-Qura, Makkah',
  muslim_world_league: 'Muslim World League',
  north_america: 'ISNA, North America',
  egyptian: 'Egyptian General Authority',
  karachi: 'University of Karachi',
  dubai: 'Dubai',
  qatar: 'Qatar',
  kuwait: 'Kuwait',
  singapore: 'Singapore, MUIS',
  turkey: 'Turkey, Diyanet',
  tehran: 'Tehran, Institute of Geophysics',
  moonsighting: 'Moonsighting Committee'
};

export const METHOD_IDS = Object.keys(METHOD_LABELS) as CalculationMethodId[];

export const MADHAB_LABELS: Record<MadhabId, string> = {
  shafi: "Shafi'i",
  hanafi: 'Hanafi'
};

export const HIGH_LATITUDE_LABELS: Record<HighLatitudeRuleId, string> = {
  middle_of_the_night: 'Middle of the night',
  seventh_of_the_night: 'Seventh of the night',
  twilight_angle: 'Twilight angle'
};

export const ACTION_LABELS: Record<PrayerAlertAction, string> = {
  full_adhan: 'Full adhan',
  fajr_adhan: 'Fajr adhan',
  short_takbeer: 'Short takbeer',
  chime: 'Chime',
  toast_only: 'Notification only',
  off: 'Off'
};

export const VOICE_KIND_LABELS: Record<VoiceCatalogItem['kind'], string> = {
  regular: 'Regular adhan',
  fajr: 'Fajr adhan',
  dua: 'After adhan'
};

export function formatClock(minutesFromMidnight: number, timeFormat: TimeFormat): string {
  const total = ((Math.round(minutesFromMidnight) % 1440) + 1440) % 1440;
  const hours = Math.floor(total / 60);
  const minutes = String(total % 60).padStart(2, '0');
  if (timeFormat === '24h') {
    return `${String(hours).padStart(2, '0')}:${minutes}`;
  }
  return `${hours % 12 === 0 ? 12 : hours % 12}:${minutes} ${hours < 12 ? 'AM' : 'PM'}`;
}

export function splitCountdown(totalSeconds: number): { hours: number; minutes: number; seconds: number } {
  const whole = Math.max(0, Math.floor(totalSeconds));
  return {
    hours: Math.floor(whole / 3600),
    minutes: Math.floor((whole % 3600) / 60),
    seconds: whole % 60
  };
}

export function formatCountdown(totalSeconds: number): string {
  const { hours, minutes, seconds } = splitCountdown(totalSeconds);
  const tail = `${String(minutes).padStart(2, '0')}m ${String(seconds).padStart(2, '0')}s`;
  return hours > 0 ? `${hours}h ${tail}` : tail;
}

export function formatShortCountdown(totalSeconds: number): string {
  const { hours, minutes } = splitCountdown(totalSeconds);
  if (hours > 0) {
    return `${hours}h ${minutes}m`;
  }
  return minutes > 0 ? `${minutes}m` : 'under a minute';
}

export function formatDuration(totalSeconds: number): string {
  const whole = Math.max(0, Math.floor(totalSeconds));
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
}

export function formatCoordinates(latitude: number, longitude: number): string {
  const lat = `${Math.abs(latitude).toFixed(4)}° ${latitude >= 0 ? 'N' : 'S'}`;
  const lng = `${Math.abs(longitude).toFixed(4)}° ${longitude >= 0 ? 'E' : 'W'}`;
  return `${lat}, ${lng}`;
}

export function formatFileSize(sizeKb: number): string {
  return sizeKb >= 1024 ? `${(sizeKb / 1024).toFixed(1)} MB` : `${Math.round(sizeKb)} KB`;
}

export function errorMessage(error: unknown, fallback: string): string {
  if (typeof error === 'string' && error.trim().length > 0) {
    return error;
  }
  if (error instanceof Error && error.message.trim().length > 0) {
    return error.message;
  }
  return fallback;
}
