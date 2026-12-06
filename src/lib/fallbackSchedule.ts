import type {
  AppSettings,
  CalculationMethodId,
  DaySchedule,
  IslamicOccasion,
  MonthDayRow,
  MonthSchedule,
  PrayerEntry,
  PrayerId,
  SolarPoint
} from '../types/nida';
import { PRAYER_IDS, PRAYER_NAMES, formatClock } from './format';

const MINUTE_MS = 60000;
const DAY_MS = 86400000;
const HORIZON_ALTITUDE = -0.833;
const CURVE_STEP_MINUTES = 10;
const KAABA = { latitude: 21.4225, longitude: 39.8262 };

const OCCASION_SCAN_DAYS = 370;
const HIJRI_LOCALE = 'en-GB-u-ca-islamic-umalqura';

const COMPASS_POINTS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];

type OccasionSeed = [id: string, month: number, day: number, name: string, arabicName: string, note: string];

const OCCASION_SEEDS: OccasionSeed[] = [
  ['islamic_new_year', 1, 1, 'Islamic New Year', 'رأس السنة الهجرية', 'The first day of Muharram and of the Hijri year.'],
  ['ashura', 1, 10, 'Day of Ashura', 'يوم عاشوراء', 'Fasting this day is a sunnah. Many also fast the 9th of Muharram.'],
  [
    'isra_miraj',
    7,
    27,
    "Isra and Mi'raj",
    'الإسراء والمعراج',
    'The Night Journey. This is the commonly observed date. The exact date is not established.'
  ],
  [
    'mid_shaban',
    8,
    15,
    "Mid-Sha'ban",
    'ليلة النصف من شعبان',
    "The night of 15 Sha'ban. The night begins at sunset on the evening before this date."
  ],
  [
    'ramadan_start',
    9,
    1,
    'First of Ramadan',
    'بداية شهر رمضان',
    'The start of the month of fasting. The real start depends on the moon sighting.'
  ],
  [
    'laylat_al_qadr',
    9,
    27,
    'Laylat al-Qadr',
    'ليلة القدر',
    'Sought in the odd nights of the last ten nights of Ramadan. The 27th is the most widely observed. The night begins at sunset on the evening before this date.'
  ],
  [
    'eid_al_fitr',
    10,
    1,
    'Eid al-Fitr',
    'عيد الفطر',
    'The end of Ramadan. The Eid prayer is in the morning. The real date depends on the moon sighting.'
  ],
  ['arafah', 12, 9, 'Day of Arafah', 'يوم عرفة', 'Fasting this day is a sunnah for those who are not on Hajj.'],
  ['eid_al_adha', 12, 10, 'Eid al-Adha', 'عيد الأضحى', 'The Festival of Sacrifice. The Eid prayer is in the morning.'],
  [
    'tashriq',
    12,
    11,
    'Days of Tashriq',
    'أيام التشريق',
    'The 11th to the 13th of Dhu al-Hijjah. Fasting is not allowed on these days.'
  ]
];

const METHOD_ANGLES: Record<CalculationMethodId, { fajr: number; isha: number; ishaInterval: number }> = {
  umm_al_qura: { fajr: 18.5, isha: 0, ishaInterval: 90 },
  muslim_world_league: { fajr: 18, isha: 17, ishaInterval: 0 },
  north_america: { fajr: 15, isha: 15, ishaInterval: 0 },
  egyptian: { fajr: 19.5, isha: 17.5, ishaInterval: 0 },
  karachi: { fajr: 18, isha: 18, ishaInterval: 0 },
  dubai: { fajr: 18.2, isha: 18.2, ishaInterval: 0 },
  qatar: { fajr: 18, isha: 0, ishaInterval: 90 },
  kuwait: { fajr: 18, isha: 17.5, ishaInterval: 0 },
  singapore: { fajr: 20, isha: 18, ishaInterval: 0 },
  turkey: { fajr: 18, isha: 17, ishaInterval: 0 },
  tehran: { fajr: 17.7, isha: 14, ishaInterval: 0 },
  moonsighting: { fajr: 18, isha: 18, ishaInterval: 0 }
};

interface SolarDay {
  declination: number;
  noonMinutes: number;
}

interface LocalDay {
  year: number;
  monthIndex: number;
  day: number;
  nowMinutes: number;
  offsetMinutes: number;
}

const toRadians = (degrees: number): number => (degrees * Math.PI) / 180;
const toDegrees = (radians: number): number => (radians * 180) / Math.PI;

function zoneOffsetMinutes(instant: Date, timeZone: string, longitude: number): number {
  try {
    const parts = new Intl.DateTimeFormat('en-US', {
      timeZone,
      hourCycle: 'h23',
      year: 'numeric',
      month: 'numeric',
      day: 'numeric',
      hour: 'numeric',
      minute: 'numeric',
      second: 'numeric'
    }).formatToParts(instant);
    const read = (type: Intl.DateTimeFormatPartTypes): number =>
      Number(parts.find((part) => part.type === type)?.value ?? 0);
    const wallClock = Date.UTC(
      read('year'),
      read('month') - 1,
      read('day'),
      read('hour'),
      read('minute'),
      read('second')
    );
    return Math.round((wallClock - instant.getTime()) / MINUTE_MS);
  } catch {
    return Math.round(longitude / 15) * 60;
  }
}

function localDay(now: Date, settings: AppSettings): LocalDay {
  const offsetMinutes = zoneOffsetMinutes(now, settings.location.timezone, settings.location.longitude);
  const shifted = new Date(now.getTime() + offsetMinutes * MINUTE_MS);
  return {
    year: shifted.getUTCFullYear(),
    monthIndex: shifted.getUTCMonth(),
    day: shifted.getUTCDate(),
    nowMinutes: shifted.getUTCHours() * 60 + shifted.getUTCMinutes() + shifted.getUTCSeconds() / 60,
    offsetMinutes
  };
}

function solarDay(year: number, monthIndex: number, day: number, longitude: number, offsetMinutes: number): SolarDay {
  const dayOfYear = Math.round((Date.UTC(year, monthIndex, day) - Date.UTC(year, 0, 0)) / DAY_MS);
  const gamma = ((2 * Math.PI) / 365) * (dayOfYear - 1);
  const declination =
    0.006918 -
    0.399912 * Math.cos(gamma) +
    0.070257 * Math.sin(gamma) -
    0.006758 * Math.cos(2 * gamma) +
    0.000907 * Math.sin(2 * gamma) -
    0.002697 * Math.cos(3 * gamma) +
    0.00148 * Math.sin(3 * gamma);
  const equationOfTime =
    229.18 *
    (0.000075 +
      0.001868 * Math.cos(gamma) -
      0.032077 * Math.sin(gamma) -
      0.014615 * Math.cos(2 * gamma) -
      0.040849 * Math.sin(2 * gamma));
  return { declination, noonMinutes: 720 - 4 * longitude - equationOfTime + offsetMinutes };
}

function altitudeAt(minutes: number, latitude: number, sun: SolarDay): number {
  const hourAngle = toRadians((minutes - sun.noonMinutes) / 4);
  const lat = toRadians(latitude);
  const sine =
    Math.sin(lat) * Math.sin(sun.declination) +
    Math.cos(lat) * Math.cos(sun.declination) * Math.cos(hourAngle);
  return toDegrees(Math.asin(Math.min(1, Math.max(-1, sine))));
}

function minutesFromNoon(altitudeDeg: number, latitude: number, sun: SolarDay): number {
  const lat = toRadians(latitude);
  const cosine =
    (Math.sin(toRadians(altitudeDeg)) - Math.sin(lat) * Math.sin(sun.declination)) /
    (Math.cos(lat) * Math.cos(sun.declination));
  return toDegrees(Math.acos(Math.min(1, Math.max(-1, cosine)))) * 4;
}

function prayerMinutes(settings: AppSettings, sun: SolarDay): Record<PrayerId, number> {
  const { latitude } = settings.location;
  const angles = METHOD_ANGLES[settings.method];
  const shadowFactor = settings.madhab === 'hanafi' ? 2 : 1;
  const asrAltitude = toDegrees(
    Math.atan(1 / (shadowFactor + Math.tan(Math.abs(toRadians(latitude) - sun.declination))))
  );
  const maghrib = sun.noonMinutes + minutesFromNoon(HORIZON_ALTITUDE, latitude, sun);
  const base: Record<PrayerId, number> = {
    fajr: sun.noonMinutes - minutesFromNoon(-angles.fajr, latitude, sun),
    sunrise: sun.noonMinutes - minutesFromNoon(HORIZON_ALTITUDE, latitude, sun),
    dhuhr: sun.noonMinutes + 1,
    asr: sun.noonMinutes + minutesFromNoon(asrAltitude, latitude, sun),
    maghrib,
    isha:
      angles.ishaInterval > 0
        ? maghrib + angles.ishaInterval
        : sun.noonMinutes + minutesFromNoon(-angles.isha, latitude, sun)
  };
  return PRAYER_IDS.reduce(
    (times, id) => ({ ...times, [id]: Math.round(base[id] + (settings.rules[id]?.offsetMinutes ?? 0)) }),
    base
  );
}

function label(locale: string, options: Intl.DateTimeFormatOptions, year: number, monthIndex: number, day: number): string {
  try {
    return new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' }).format(
      new Date(Date.UTC(year, monthIndex, day, 12))
    );
  } catch {
    return '';
  }
}

function isoDate(year: number, monthIndex: number, day: number): string {
  return `${year}-${String(monthIndex + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

function createHijriNumbers(): Intl.DateTimeFormat | null {
  try {
    const format = new Intl.DateTimeFormat(HIJRI_LOCALE, { month: 'numeric', day: 'numeric', timeZone: 'UTC' });
    return format.resolvedOptions().calendar === 'islamic-umalqura' ? format : null;
  } catch {
    return null;
  }
}

const HIJRI_NUMBERS = createHijriNumbers();

function occasionOn(year: number, monthIndex: number, day: number): OccasionSeed | undefined {
  if (!HIJRI_NUMBERS) {
    return undefined;
  }
  const parts = HIJRI_NUMBERS.formatToParts(new Date(Date.UTC(year, monthIndex, day, 12)));
  const read = (type: Intl.DateTimeFormatPartTypes): number =>
    Number(parts.find((part) => part.type === type)?.value);
  const hijriMonth = read('month');
  const hijriDay = read('day');
  return OCCASION_SEEDS.find((seed) => seed[1] === hijriMonth && seed[2] === hijriDay);
}

function qiblaBearing(latitude: number, longitude: number): number {
  const lat = toRadians(latitude);
  const deltaLongitude = toRadians(KAABA.longitude - longitude);
  const y = Math.sin(deltaLongitude);
  const x = Math.cos(lat) * Math.tan(toRadians(KAABA.latitude)) - Math.sin(lat) * Math.cos(deltaLongitude);
  return (toDegrees(Math.atan2(y, x)) + 360) % 360;
}

export function buildDaySchedule(
  settings: AppSettings,
  muted: ReadonlySet<PrayerId>,
  now: Date = new Date()
): DaySchedule {
  const { latitude, longitude } = settings.location;
  const local = localDay(now, settings);
  const sun = solarDay(local.year, local.monthIndex, local.day, longitude, local.offsetMinutes);
  const times = prayerMinutes(settings, sun);
  const midnightMs = Date.UTC(local.year, local.monthIndex, local.day) - local.offsetMinutes * MINUTE_MS;
  const nextId = PRAYER_IDS.find((id) => id !== 'sunrise' && times[id] > local.nowMinutes) ?? null;

  const prayers: PrayerEntry[] = PRAYER_IDS.map((id) => ({
    id,
    name: PRAYER_NAMES[id].name,
    arabicName: PRAYER_NAMES[id].arabic,
    timestampMs: midnightMs + times[id] * MINUTE_MS,
    minutesFromMidnight: times[id],
    formattedTime: formatClock(times[id], settings.timeFormat),
    isPast: times[id] <= local.nowMinutes,
    isNext: id === nextId,
    isMuted: muted.has(id)
  }));

  const fajr = prayers[0];
  const nextPrayer =
    prayers.find((prayer) => prayer.isNext) ??
    { ...fajr, timestampMs: fajr.timestampMs + DAY_MS, isPast: false, isNext: true };

  const solarCurve: SolarPoint[] = [];
  for (let minutes = 0; minutes <= 1440; minutes += CURVE_STEP_MINUTES) {
    solarCurve.push({ minutes, altitudeDeg: Math.round(altitudeAt(minutes, latitude, sun) * 10) / 10 });
  }

  const bearing = qiblaBearing(latitude, longitude);

  return {
    dateIso: isoDate(local.year, local.monthIndex, local.day),
    gregorianLabel: label(
      'en-GB',
      { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' },
      local.year,
      local.monthIndex,
      local.day
    ),
    hijriLabel: label(
      HIJRI_LOCALE,
      { day: 'numeric', month: 'long', year: 'numeric' },
      local.year,
      local.monthIndex,
      local.day
    ),
    hijriArabic: label(
      'ar-SA-u-ca-islamic-umalqura',
      { day: 'numeric', month: 'long', year: 'numeric' },
      local.year,
      local.monthIndex,
      local.day
    ),
    qiblaDegrees: Math.round(bearing * 10) / 10,
    qiblaCompass: COMPASS_POINTS[Math.floor((bearing + 22.5) / 45) % 8],
    nowMinutes: local.nowMinutes,
    prayers,
    nextPrayer,
    secondsToNext: Math.max(0, Math.round((nextPrayer.timestampMs - now.getTime()) / 1000)),
    solarCurve
  };
}

export function buildMonthSchedule(
  settings: AppSettings,
  year: number,
  month: number,
  now: Date = new Date()
): MonthSchedule {
  const monthIndex = month - 1;
  const today = localDay(now, settings);
  const dayCount = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const hijriMonth = (day: number): string =>
    label(HIJRI_LOCALE, { month: 'long', year: 'numeric' }, year, monthIndex, day);

  const days: MonthDayRow[] = Array.from({ length: dayCount }, (_, index) => {
    const day = index + 1;
    const noon = new Date(Date.UTC(year, monthIndex, day, 12));
    const offsetMinutes = zoneOffsetMinutes(noon, settings.location.timezone, settings.location.longitude);
    const sun = solarDay(year, monthIndex, day, settings.location.longitude, offsetMinutes);
    const times = prayerMinutes(settings, sun);
    const clock = (id: PrayerId): string => formatClock(times[id], settings.timeFormat);
    return {
      dateIso: isoDate(year, monthIndex, day),
      dayNumber: day,
      weekdayShort: label('en-GB', { weekday: 'short' }, year, monthIndex, day),
      hijriShort: label(HIJRI_LOCALE, { day: 'numeric', month: 'short' }, year, monthIndex, day),
      fajr: clock('fajr'),
      sunrise: clock('sunrise'),
      dhuhr: clock('dhuhr'),
      asr: clock('asr'),
      maghrib: clock('maghrib'),
      isha: clock('isha'),
      isToday: today.year === year && today.monthIndex === monthIndex && today.day === day,
      occasion: occasionOn(year, monthIndex, day)?.[3] ?? null
    };
  });

  const firstHijri = hijriMonth(1);
  const lastHijri = hijriMonth(dayCount);

  return {
    year,
    month,
    monthLabel: label('en-GB', { month: 'long', year: 'numeric' }, year, monthIndex, 1),
    hijriSpan: firstHijri === lastHijri ? firstHijri : `${firstHijri} to ${lastHijri}`,
    days
  };
}

export function buildUpcomingOccasions(
  settings: AppSettings,
  limit: number,
  now: Date = new Date()
): IslamicOccasion[] {
  const today = localDay(now, settings);
  const wanted = Math.min(Math.max(0, Math.floor(limit) || 0), OCCASION_SEEDS.length);
  const found: IslamicOccasion[] = [];
  for (let daysUntil = 0; daysUntil <= OCCASION_SCAN_DAYS && found.length < wanted; daysUntil += 1) {
    const date = new Date(Date.UTC(today.year, today.monthIndex, today.day + daysUntil));
    const year = date.getUTCFullYear();
    const monthIndex = date.getUTCMonth();
    const day = date.getUTCDate();
    const seed = occasionOn(year, monthIndex, day);
    if (!seed || found.some((item) => item.id === seed[0])) {
      continue;
    }
    const [id, hijriMonth, hijriDay, name, arabicName, note] = seed;
    found.push({
      id,
      name,
      arabicName,
      hijriMonth,
      hijriDay,
      hijriLabel: label(HIJRI_LOCALE, { day: 'numeric', month: 'long', year: 'numeric' }, year, monthIndex, day),
      gregorianIso: isoDate(year, monthIndex, day),
      gregorianLabel: label('en-US', { month: 'short', day: 'numeric', year: 'numeric' }, year, monthIndex, day),
      daysUntil,
      isToday: daysUntil === 0,
      note
    });
  }
  return found;
}
