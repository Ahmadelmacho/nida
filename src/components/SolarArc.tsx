import { useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { KeyboardEvent, PointerEvent } from 'react';
import { formatClock } from '../lib/format';
import type { DaySchedule, SolarPoint, TimeFormat } from '../types/nida';

interface SolarArcProps {
  schedule: DaySchedule;
  nowMinutes: number;
  timeFormat: TimeFormat;
}

const DAY_MINUTES = 1440;
const HEIGHT = 140;
const PAD_TOP = 12;
const PAD_BOTTOM = 24;
const FALLBACK_WIDTH = 760;
const KEY_STEP_MINUTES = 10;
const KEY_LEAP_MINUTES = 60;
const MIN_ALTITUDE_SPAN = 10;
const TICK_MINUTES = [0, 360, 720, 1080, 1440];

function altitudeAt(curve: SolarPoint[], minutes: number): number {
  if (minutes <= curve[0].minutes) {
    return curve[0].altitudeDeg;
  }
  for (let index = 1; index < curve.length; index += 1) {
    const after = curve[index];
    if (minutes <= after.minutes) {
      const before = curve[index - 1];
      const span = after.minutes - before.minutes;
      const ratio = span === 0 ? 1 : (minutes - before.minutes) / span;
      return before.altitudeDeg + (after.altitudeDeg - before.altitudeDeg) * ratio;
    }
  }
  return curve[curve.length - 1].altitudeDeg;
}

function describeAltitude(altitudeDeg: number): string {
  const degrees = Math.abs(Math.round(altitudeDeg));
  return altitudeDeg >= 0 ? `sun ${degrees}° above the horizon` : `sun ${degrees}° below the horizon`;
}

function tickLabel(minutes: number, timeFormat: TimeFormat): string {
  const hour = (minutes / 60) % 24;
  if (timeFormat === '24h') {
    return String(minutes / 60).padStart(2, '0');
  }
  return `${hour % 12 === 0 ? 12 : hour % 12} ${hour < 12 ? 'AM' : 'PM'}`;
}

export function SolarArc({ schedule, nowMinutes, timeFormat }: SolarArcProps) {
  const clipId = useId();
  const stage = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(FALLBACK_WIDTH);
  const [scrub, setScrub] = useState<number | null>(null);

  useLayoutEffect(() => {
    const element = stage.current;
    if (!element) {
      return;
    }
    const measure = (): void => {
      if (element.clientWidth > 0) {
        setWidth(element.clientWidth);
      }
    };
    measure();
    if (typeof ResizeObserver === 'undefined') {
      return;
    }
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const curve = useMemo(
    () => [...schedule.solarCurve].sort((first, second) => first.minutes - second.minutes),
    [schedule.solarCurve]
  );

  if (curve.length < 2) {
    return (
      <section className="solar-arc" aria-label="Solar arc">
        <p className="notice">The sun path is not available for this day.</p>
      </section>
    );
  }

  const altitudes = curve.map((point) => point.altitudeDeg);
  const top = Math.max(...altitudes, MIN_ALTITUDE_SPAN);
  const bottom = Math.min(...altitudes, -MIN_ALTITUDE_SPAN);
  const plotHeight = HEIGHT - PAD_TOP - PAD_BOTTOM;
  const x = (minutes: number): number => (minutes / DAY_MINUTES) * width;
  const y = (altitudeDeg: number): number => PAD_TOP + ((top - altitudeDeg) / (top - bottom)) * plotHeight;
  const point = (minutes: number): SolarPoint => ({ minutes, altitudeDeg: altitudeAt(curve, minutes) });
  const line = (points: SolarPoint[]): string =>
    points
      .map((item, index) => `${index === 0 ? 'M' : 'L'}${x(item.minutes).toFixed(1)} ${y(item.altitudeDeg).toFixed(1)}`)
      .join(' ');

  const horizonY = y(0);
  const now = Math.min(DAY_MINUTES, Math.max(0, nowMinutes));
  const sun = point(now);
  const elapsed = [...curve.filter((item) => item.minutes < now), sun];
  const upcoming = [sun, ...curve.filter((item) => item.minutes > now)];
  const daylight = `${line(curve)} L${width} ${horizonY.toFixed(1)} L0 ${horizonY.toFixed(1)} Z`;

  const probe = scrub === null ? null : point(scrub);
  const nearest =
    scrub === null
      ? null
      : schedule.prayers.reduce<DaySchedule['prayers'][number] | null>(
          (closest, prayer) =>
            closest === null ||
            Math.abs(prayer.minutesFromMidnight - scrub) < Math.abs(closest.minutesFromMidnight - scrub)
              ? prayer
              : closest,
          null
        );

  const readout = probe
    ? [
        formatClock(probe.minutes, timeFormat),
        describeAltitude(probe.altitudeDeg),
        nearest ? `nearest ${nearest.name} ${nearest.formattedTime}` : ''
      ]
        .filter(Boolean)
        .join(' · ')
    : `Now ${formatClock(now, timeFormat)} · ${describeAltitude(sun.altitudeDeg)}`;

  const handlePointerMove = (event: PointerEvent<HTMLDivElement>): void => {
    const bounds = event.currentTarget.getBoundingClientRect();
    if (bounds.width === 0) {
      return;
    }
    const ratio = Math.min(1, Math.max(0, (event.clientX - bounds.left) / bounds.width));
    setScrub(Math.round(ratio * DAY_MINUTES));
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLDivElement>): void => {
    const step = event.shiftKey ? KEY_LEAP_MINUTES : KEY_STEP_MINUTES;
    const from = scrub ?? Math.round(now);
    const targets: Record<string, number> = {
      ArrowLeft: from - step,
      ArrowRight: from + step,
      Home: 0,
      End: DAY_MINUTES
    };
    if (event.key === 'Escape') {
      setScrub(null);
      return;
    }
    if (event.key in targets) {
      event.preventDefault();
      setScrub(Math.min(DAY_MINUTES, Math.max(0, targets[event.key])));
    }
  };

  return (
    <section className="solar-arc" aria-label="Solar arc">
      <p className="solar-arc-readout">{readout}</p>
      <div
        ref={stage}
        className="solar-arc-stage"
        role="slider"
        tabIndex={0}
        aria-label="Scrub through the day"
        aria-valuemin={0}
        aria-valuemax={DAY_MINUTES}
        aria-valuenow={Math.round(scrub ?? now)}
        aria-valuetext={readout}
        onPointerMove={handlePointerMove}
        onPointerLeave={() => setScrub(null)}
        onBlur={() => setScrub(null)}
        onKeyDown={handleKeyDown}
      >
        <svg viewBox={`0 0 ${width} ${HEIGHT}`} height={HEIGHT} aria-hidden="true">
          <clipPath id={clipId}>
            <rect x="0" y="0" width={width} height={horizonY} />
          </clipPath>
          <path className="solar-arc-daylight" d={daylight} clipPath={`url(#${clipId})`} />
          <line className="solar-arc-horizon" x1="0" x2={width} y1={horizonY} y2={horizonY} />
          <path className="solar-arc-upcoming" d={line(upcoming)} />
          <path className="solar-arc-elapsed" d={line(elapsed)} />
          {TICK_MINUTES.map((minutes, index) => (
            <text
              key={minutes}
              className="solar-arc-tick"
              x={x(minutes)}
              y={HEIGHT - 6}
              textAnchor={index === 0 ? 'start' : index === TICK_MINUTES.length - 1 ? 'end' : 'middle'}
            >
              {tickLabel(minutes, timeFormat)}
            </text>
          ))}
          {schedule.prayers.map((prayer) => (
            <circle
              key={prayer.id}
              className="solar-arc-prayer"
              data-past={prayer.isPast}
              data-next={prayer.isNext}
              cx={x(prayer.minutesFromMidnight)}
              cy={y(altitudeAt(curve, prayer.minutesFromMidnight))}
              r="3.5"
            />
          ))}
          <circle className="solar-arc-sun" cx={x(sun.minutes)} cy={y(sun.altitudeDeg)} r="5.5" />
          {probe && (
            <g>
              <line
                className="solar-arc-crosshair"
                x1={x(probe.minutes)}
                x2={x(probe.minutes)}
                y1={PAD_TOP - 6}
                y2={HEIGHT - PAD_BOTTOM + 4}
              />
              <circle className="solar-arc-probe" cx={x(probe.minutes)} cy={y(probe.altitudeDeg)} r="3.5" />
            </g>
          )}
        </svg>
      </div>
    </section>
  );
}
