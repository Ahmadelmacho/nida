import {
  VALID_MARKS,
  VALID_PRAYER_IDS,
  VALID_PREF_SECTIONS,
  type PrefSection,
  type PrefSyncItem,
  type PrayerId,
  type PrayerMark,
  type TrackerSyncItem
} from './types';

const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/;
const MAX_PREF_JSON_BYTES = 16 * 1024;
export const MAX_FUTURE_SKEW_MS = 5 * 60 * 1000;
export const MAX_BATCH_TRACKER = 500;

export function isValidIsoDate(dateIso: string): boolean {
  const match = ISO_DATE_RE.exec(dateIso);
  if (!match) {
    return false;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  if (year < 2000 || year > 2100 || month < 1 || month > 12 || day < 1 || day > 31) {
    return false;
  }
  const check = new Date(Date.UTC(year, month - 1, day));
  return (
    check.getUTCFullYear() === year &&
    check.getUTCMonth() === month - 1 &&
    check.getUTCDate() === day
  );
}

export function clampTimestamp(ts: number, nowMs = Date.now()): number {
  const truncated = Math.trunc(ts);
  if (truncated < 0) {
    return 0;
  }
  return Math.min(truncated, nowMs + MAX_FUTURE_SKEW_MS);
}

export function sanitizeTrackerItem(raw: unknown, nowMs = Date.now()): TrackerSyncItem | null {
  if (!raw || typeof raw !== 'object') {
    return null;
  }
  const obj = raw as Record<string, unknown>;
  const dateIso = typeof obj.dateIso === 'string' ? obj.dateIso : '';
  const prayerId = typeof obj.prayerId === 'string' ? obj.prayerId : '';
  const status = obj.status === null || obj.status === undefined ? null : String(obj.status);
  const updatedAtMs = Number(obj.updatedAtMs);

  if (!isValidIsoDate(dateIso)) {
    return null;
  }
  if (!VALID_PRAYER_IDS.has(prayerId)) {
    return null;
  }
  if (status !== null && !VALID_MARKS.has(status)) {
    return null;
  }
  if (!Number.isFinite(updatedAtMs) || updatedAtMs < 0) {
    return null;
  }
  return {
    dateIso,
    prayerId: prayerId as PrayerId,
    status: status as PrayerMark | null,
    updatedAtMs: clampTimestamp(updatedAtMs, nowMs)
  };
}

export function sanitizePrefEntries(
  raw: unknown,
  nowMs = Date.now()
): Array<[PrefSection, PrefSyncItem, string]> {
  if (!raw || typeof raw !== 'object') {
    return [];
  }
  const results: Array<[PrefSection, PrefSyncItem, string]> = [];
  for (const [section, entry] of Object.entries(raw as Record<string, unknown>)) {
    if (!VALID_PREF_SECTIONS.has(section) || !entry || typeof entry !== 'object') {
      continue;
    }
    const obj = entry as Record<string, unknown>;
    const updatedAtMs = Number(obj.updatedAtMs);
    if (!Number.isFinite(updatedAtMs) || updatedAtMs < 0 || obj.value === undefined) {
      continue;
    }
    const serialized = JSON.stringify(obj.value);
    if (!serialized || serialized.length > MAX_PREF_JSON_BYTES) {
      continue;
    }
    results.push([
      section as PrefSection,
      { value: obj.value, updatedAtMs: clampTimestamp(updatedAtMs, nowMs) },
      serialized
    ]);
  }
  return results;
}
