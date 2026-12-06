import { useEffect, useState } from 'react';
import { csvFileName, monthToCsv } from '../lib/csv';
import { errorMessage } from '../lib/format';
import { nida, saveCsvFile } from '../lib/tauri';
import type { IslamicOccasion, MonthSchedule } from '../types/nida';

interface CalendarViewProps {
  todayIso: string;
  refreshKey: string;
}

interface MonthRef {
  year: number;
  month: number;
}

const OCCASION_FETCH_COUNT = 10;
const OCCASION_STRIP_COUNT = 4;

function occasionDistance(occasion: IslamicOccasion): string {
  if (occasion.isToday) {
    return 'today';
  }
  return occasion.daysUntil === 1 ? 'tomorrow' : `in ${occasion.daysUntil} days`;
}

function monthOf(dateIso: string): MonthRef {
  const [year, month] = dateIso.split('-').map(Number);
  return { year, month };
}

function shift({ year, month }: MonthRef, delta: number): MonthRef {
  const index = year * 12 + (month - 1) + delta;
  return { year: Math.floor(index / 12), month: (index % 12) + 1 };
}

export function CalendarView({ todayIso, refreshKey }: CalendarViewProps) {
  const [target, setTarget] = useState<MonthRef>(() => monthOf(todayIso));
  const [data, setData] = useState<MonthSchedule | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [exportNote, setExportNote] = useState<{ text: string; failed: boolean } | null>(null);
  const [retryCount, setRetryCount] = useState(0);
  const [occasions, setOccasions] = useState<IslamicOccasion[]>([]);
  const [allOccasions, setAllOccasions] = useState(false);

  useEffect(() => {
    let cancelled = false;
    nida
      .getUpcomingOccasions(OCCASION_FETCH_COUNT)
      .then((list) => {
        if (!cancelled) {
          setOccasions(list);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [todayIso]);

  useEffect(() => {
    let cancelled = false;
    nida
      .getMonthSchedule(target.year, target.month)
      .then((month) => {
        if (!cancelled) {
          setData(month);
          setError(null);
        }
      })
      .catch((cause) => {
        if (!cancelled) {
          setError(errorMessage(cause, 'This month could not be calculated. Check your location and try again.'));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [target, refreshKey, retryCount]);

  const go = (next: MonthRef): void => {
    setExportNote(null);
    setTarget(next);
  };

  const retry = (): void => {
    setError(null);
    setRetryCount((count) => count + 1);
  };

  const exportCsv = (): void => {
    if (!data) {
      return;
    }
    const fileName = csvFileName(data);
    setExportNote(null);
    saveCsvFile(fileName, monthToCsv(data))
      .then((saved) => setExportNote(saved ? { text: `Exported ${fileName}`, failed: false } : null))
      .catch((cause) =>
        setExportNote({
          text: errorMessage(cause, 'The CSV file could not be written. Try again.'),
          failed: true
        })
      );
  };

  const showing = data && data.year === target.year && data.month === target.month ? data : null;
  const shownOccasions = allOccasions ? occasions : occasions.slice(0, OCCASION_STRIP_COUNT);
  const thisMonth = monthOf(todayIso);
  const onThisMonth = target.year === thisMonth.year && target.month === thisMonth.month;

  return (
    <div className="screen">
      {occasions.length > 0 && (
        <section aria-labelledby="occasions-title">
          <div className="occasion-head mb-2 flex items-center justify-between gap-3">
            <h2 id="occasions-title" className="text-(length:--text-md) font-semibold">
              Upcoming Islamic occasions
            </h2>
            {occasions.length > OCCASION_STRIP_COUNT && (
              <button
                type="button"
                className="btn btn-quiet"
                aria-expanded={allOccasions}
                aria-controls="occasions-list"
                onClick={() => setAllOccasions((open) => !open)}
              >
                {allOccasions ? 'Show fewer' : 'View all'}
              </button>
            )}
          </div>
          <ul id="occasions-list" className="occasion-list">
            {shownOccasions.map((occasion) => (
              <li key={occasion.id} className="occasion-row" data-today={occasion.isToday}>
                <span className="occasion-name">{occasion.name}</span>
                <span className="occasion-meta">
                  {occasion.hijriLabel} · {occasion.gregorianLabel} · {occasionDistance(occasion)}
                </span>
                {allOccasions && <span className="occasion-meta basis-full">{occasion.note}</span>}
              </li>
            ))}
          </ul>
        </section>
      )}

      <div className="calendar-bar" role="group" aria-label="Month">
        <button type="button" className="btn" onClick={() => go(shift(target, -1))}>
          Previous
        </button>
        <div className="calendar-heading" aria-live="polite">
          <strong>{showing?.monthLabel ?? data?.monthLabel ?? 'Calendar'}</strong>
          <span className="muted-text">{showing?.hijriSpan ?? ''}</span>
        </div>
        <button type="button" className="btn" onClick={() => go(shift(target, 1))}>
          Next
        </button>
        <button type="button" className="btn" disabled={onThisMonth} onClick={() => go(thisMonth)}>
          Today
        </button>
        <button type="button" className="btn" disabled={!showing} onClick={exportCsv}>
          Export CSV
        </button>
      </div>

      {exportNote && (
        <p className={exportNote.failed ? 'field-error' : 'picker-status'} role={exportNote.failed ? 'alert' : 'status'}>
          {exportNote.text}
        </p>
      )}

      {error && (
        <div className="state-panel" role="alert">
          <strong>{error}</strong>
          <button type="button" className="btn" onClick={retry}>
            Recalculate month
          </button>
        </div>
      )}

      {!error && !showing && (
        <p className="state-panel" role="status">
          Calculating the month
        </p>
      )}

      {!error && showing && showing.days.length === 0 && (
        <p className="state-panel">No prayer times were returned for this month.</p>
      )}

      {!error && showing && showing.days.length > 0 && (
        <div className="table-scroll-wrap">
          <table className="data-table calendar-table">
            <thead>
              <tr>
                <th scope="col">Day</th>
                <th scope="col">Hijri</th>
                <th scope="col">Fajr</th>
                <th scope="col">Sunrise</th>
                <th scope="col">Dhuhr</th>
                <th scope="col">Asr</th>
                <th scope="col">Maghrib</th>
                <th scope="col">Isha</th>
              </tr>
            </thead>
            <tbody>
              {showing.days.map((day) => (
                <tr key={day.dateIso} aria-current={day.isToday ? 'date' : undefined}>
                  <th scope="row">
                    <span className="calendar-weekday">{day.weekdayShort}</span>
                    {day.dayNumber}
                  </th>
                  <td>
                    {day.hijriShort}
                    {day.occasion && <span className="calendar-occasion text-(--accent)"> · {day.occasion}</span>}
                  </td>
                  <td>{day.fajr}</td>
                  <td>{day.sunrise}</td>
                  <td>{day.dhuhr}</td>
                  <td>{day.asr}</td>
                  <td>{day.maghrib}</td>
                  <td>{day.isha}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
