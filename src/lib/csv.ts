import type { MonthSchedule } from '../types/nida';

const HEADER = ['Date', 'Weekday', 'Hijri', 'Fajr', 'Sunrise', 'Dhuhr', 'Asr', 'Maghrib', 'Isha'];

function cell(value: string): string {
  return /[",\r\n]/.test(value) ? `"${value.split('"').join('""')}"` : value;
}

export function monthToCsv(month: MonthSchedule): string {
  const rows = month.days.map((day) => [
    day.dateIso,
    day.weekdayShort,
    day.hijriShort,
    day.fajr,
    day.sunrise,
    day.dhuhr,
    day.asr,
    day.maghrib,
    day.isha
  ]);
  return [HEADER, ...rows].map((row) => row.map(cell).join(',')).join('\r\n');
}

export function csvFileName(month: MonthSchedule): string {
  return `nida-${month.year}-${String(month.month).padStart(2, '0')}.csv`;
}
