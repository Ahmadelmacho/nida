import { useRef, useState } from 'react';
import { PRAYER_NAMES } from '../lib/format';
import { trackerKey, useTracker } from '../lib/hooks';
import type { PrayerId, PrayerMark } from '../types/nida';

interface TrackerViewProps {
  todayIso: string;
}

interface PrayerCheckCircleProps {
  status: PrayerMark | null | undefined;
  size?: number;
}

const DAY_MS = 86400000;
const TODAY_CIRCLE_PX = 36;
const LEGEND_CIRCLE_PX = 16;
const GLYPH_RATIO = 0.55;
const CHECK_PATH = 'M5.5 12.5l4.5 4.5 8.5-9.5';
const CROSS_PATH = 'M7 7l10 10M17 7L7 17';
const TRACKED_PRAYERS: PrayerId[] = ['fajr', 'dhuhr', 'asr', 'maghrib', 'isha'];
const LEGEND_MARKS: PrayerMark[] = ['on_time', 'late', 'missed'];

const MARK_WORDS: Record<PrayerMark | 'unset', string> = {
  unset: 'Not marked',
  on_time: 'On time',
  late: 'Late',
  missed: 'Missed'
};

const utcFormat = (options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat =>
  new Intl.DateTimeFormat('en-GB', { ...options, timeZone: 'UTC' });

const WEEKDAY_SHORT = utcFormat({ weekday: 'short' });
const DAY_LONG = utcFormat({ weekday: 'long', day: 'numeric', month: 'long' });
const DAY_MONTH = utcFormat({ day: 'numeric', month: 'short' });
const DAY_MONTH_YEAR = utcFormat({ day: 'numeric', month: 'short', year: 'numeric' });

const toDate = (dateIso: string): Date => new Date(`${dateIso}T00:00:00Z`);

function shiftIso(dateIso: string, days: number): string {
  return new Date(toDate(dateIso).getTime() + days * DAY_MS).toISOString().slice(0, 10);
}

function weekOf(dateIso: string): string[] {
  const monday = shiftIso(dateIso, -((toDate(dateIso).getUTCDay() + 6) % 7));
  return Array.from({ length: 7 }, (_, index) => shiftIso(monday, index));
}

const markWords = (mark: PrayerMark | undefined): string => MARK_WORDS[mark ?? 'unset'];

export function PrayerCheckCircle({ status, size }: PrayerCheckCircleProps) {
  const glyph = size ? size * GLYPH_RATIO : undefined;
  const previousRef = useRef<PrayerMark | null | undefined>(status);
  const [animate, setAnimate] = useState(false);
  if (previousRef.current !== status) {
    previousRef.current = status;
    if (status && !animate) {
      setAnimate(true);
    }
  }
  return (
    <span
      className="pcheck"
      data-status={status ?? 'unset'}
      data-animate={animate && Boolean(status) ? 'true' : undefined}
      style={size ? { width: size, height: size } : undefined}
      aria-hidden="true"
    >
      {status && (
        <svg
          key={status}
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="3"
          strokeLinecap="round"
          strokeLinejoin="round"
          style={glyph ? { width: glyph, height: glyph } : undefined}
        >
          <path d={status === 'missed' ? CROSS_PATH : CHECK_PATH} />
        </svg>
      )}
    </span>
  );
}

export function TrackerView({ todayIso }: TrackerViewProps) {
  const [weekOffset, setWeekOffset] = useState(0);
  const days = weekOf(shiftIso(todayIso, weekOffset * 7));
  const from = days[0] < todayIso ? days[0] : todayIso;
  const to = days[6] > todayIso ? days[6] : todayIso;
  const { marks, loading, loadError, retryLoad, cycleMark, failed } = useTracker(from, to);
  const blocked = loading || Boolean(loadError);

  const counts: Record<PrayerMark, number> = { on_time: 0, late: 0, missed: 0 };
  days.forEach((day) =>
    TRACKED_PRAYERS.forEach((prayerId) => {
      const mark = marks.get(trackerKey(day, prayerId));
      if (mark) {
        counts[mark] += 1;
      }
    })
  );
  const weekLabel = `${DAY_MONTH.format(toDate(days[0]))} to ${DAY_MONTH_YEAR.format(toDate(days[6]))}`;

  return (
    <div className="screen">
      <div className="tracker-head">
        <div>
          <h1 className="screen-title">Prayer Tracker</h1>
          <p className="muted-text numeric" role="status">
            {counts.on_time} on time · {counts.late} late · {counts.missed} missed
          </p>
        </div>
        <div className="tracker-nav" role="group" aria-label="Week">
          <span className="muted-text numeric">{weekLabel}</span>
          <button type="button" className="btn" onClick={() => setWeekOffset((offset) => offset - 1)}>
            Previous
          </button>
          <button type="button" className="btn" disabled={weekOffset === 0} onClick={() => setWeekOffset(0)}>
            This week
          </button>
          <button
            type="button"
            className="btn"
            disabled={weekOffset === 0}
            onClick={() => setWeekOffset((offset) => offset + 1)}
          >
            Next
          </button>
        </div>
      </div>

      <section
        className="tracker-today mb-4"
        aria-label="Today's prayers"
      >
        {TRACKED_PRAYERS.map((prayerId) => {
          const mark = marks.get(trackerKey(todayIso, prayerId));
          const { name } = PRAYER_NAMES[prayerId];
          return (
            <button
              key={prayerId}
              type="button"
              className="tracker-today-btn flex flex-col items-center gap-1 py-2.5 disabled:pointer-events-none data-[dim=true]:opacity-40"
              disabled={blocked}
              data-dim={Boolean(loadError)}
              aria-label={`${name} today, ${markWords(mark).toLowerCase()}`}
              onClick={() => cycleMark(todayIso, prayerId)}
            >
              <PrayerCheckCircle status={mark} size={TODAY_CIRCLE_PX} />
              <span className="tracker-today-name mt-1 font-semibold">{name}</span>
              <span className="tracker-today-state text-(length:--text-sm) text-(--ink-2)">{markWords(mark)}</span>
            </button>
          );
        })}
      </section>

      {loadError && (
        <div className="state-panel" role="alert">
          <strong>{loadError}</strong>
          <button type="button" className="btn" onClick={retryLoad}>
            Try again
          </button>
        </div>
      )}

      {failed && (
        <p className="field-error" role="alert">
          The prayer tracker did not respond. Tap a circle to try again.
        </p>
      )}

      <div className="tracker-table-wrap">
        <table className="tracker-table">
          <caption className="visually-hidden">Week of {weekLabel}</caption>
          <thead>
            <tr>
              <th scope="col">
                <span className="visually-hidden">Prayer</span>
              </th>
              {days.map((day) => {
                const isToday = day === todayIso;
                return (
                  <th
                    key={day}
                    scope="col"
                    className={isToday ? 'bg-(--accent-wash)' : undefined}
                    data-today={isToday}
                    aria-current={isToday ? 'date' : undefined}
                  >
                    <span className={isToday ? 'font-semibold text-(--accent)' : undefined}>
                      {WEEKDAY_SHORT.format(toDate(day))} {Number(day.slice(8))}
                    </span>
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {TRACKED_PRAYERS.map((prayerId) => {
              const { name } = PRAYER_NAMES[prayerId];
              return (
                <tr key={prayerId}>
                  <th scope="row">{name}</th>
                  {days.map((day) => {
                    const mark = marks.get(trackerKey(day, prayerId));
                    const isToday = day === todayIso;
                    return (
                      <td key={day} className={isToday ? 'bg-(--accent-wash)' : undefined} data-today={isToday}>
                        <button
                          type="button"
                          className="tracker-cell-btn disabled:pointer-events-none data-[dim=true]:opacity-40"
                          disabled={blocked || day > todayIso}
                          data-dim={Boolean(loadError) || day > todayIso}
                          aria-label={`${name}, ${DAY_LONG.format(toDate(day))}, ${markWords(mark).toLowerCase()}`}
                          onClick={() => cycleMark(day, prayerId)}
                        >
                          <PrayerCheckCircle status={mark} />
                        </button>
                      </td>
                    );
                  })}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <p className="tracker-legend">
        {LEGEND_MARKS.map((mark) => (
          <span key={mark} className="tracker-legend-item">
            <PrayerCheckCircle status={mark} size={LEGEND_CIRCLE_PX} />
            {MARK_WORDS[mark]}
          </span>
        ))}
      </p>
    </div>
  );
}

export default TrackerView;
