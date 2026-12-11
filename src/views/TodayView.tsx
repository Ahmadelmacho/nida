import { useState } from 'react';
import { OdometerClock } from '../components/OdometerClock';
import { QiblaModal } from '../components/QiblaModal';
import { SnoozeBanner } from '../components/SnoozeBanner';
import { SolarArc } from '../components/SolarArc';
import { METHOD_LABELS, formatClock, formatShortCountdown } from '../lib/format';
import { trackerKey, useLiveSchedule, useSnoozes, useTracker } from '../lib/hooks';
import type {
  AppSettings,
  AudioPlaybackState,
  DaySchedule,
  PrayerEntry,
  PrayerId,
  PrayerMark,
  VoiceCatalogItem
} from '../types/nida';
import { PrayerCheckCircle } from './TrackerView';

interface TodayViewProps {
  settings: AppSettings;
  schedule: DaySchedule;
  receivedAt: number;
  refresh: () => void;
  audio: AudioPlaybackState;
  voices: VoiceCatalogItem[] | null;
  onToggleMute: (prayerId: PrayerId) => void;
  onTestAdhan: (prayerId: PrayerId) => void;
  onStopAudio: () => void;
}

const MARK_LABELS: Record<PrayerMark, string> = {
  on_time: 'on time',
  late: 'late',
  missed: 'missed'
};

const MINUTE_MS = 60_000;

function rowState(prayer: PrayerEntry): { label: string; kind: 'muted' | 'next' | 'past' | 'upcoming' } {
  if (prayer.isPast) {
    return { label: 'Passed', kind: 'past' };
  }
  if (prayer.isMuted) {
    return { label: 'Muted', kind: 'muted' };
  }
  if (prayer.isNext) {
    return { label: 'Next', kind: 'next' };
  }
  return { label: '', kind: 'upcoming' };
}

function checkLabel(prayerName: string, mark: PrayerMark | undefined): string {
  return mark ? `${prayerName} marked ${MARK_LABELS[mark]}, click to change` : `Mark ${prayerName} prayer`;
}

export function prayerWindowProgress(
  schedule: DaySchedule,
  secondsToNext: number
): { startLabel: string; endLabel: string; ratio: number } | null {
  const next = schedule.nextPrayer;
  if (!next || !Number.isFinite(next.timestampMs) || !Number.isFinite(secondsToNext)) {
    return null;
  }
  const endMs = next.timestampMs;
  const nowMs = endMs - Math.max(0, secondsToNext) * 1000;
  const todayNext = schedule.prayers.find((item) => item.isNext);

  let startMs: number;
  let startLabel: string;

  if (!todayNext) {
    const isha = schedule.prayers.find((item) => item.id === 'isha');
    if (isha && Number.isFinite(isha.timestampMs) && isha.timestampMs <= nowMs && isha.timestampMs < endMs) {
      startMs = isha.timestampMs;
      startLabel = `${isha.name} ${isha.formattedTime}`;
    } else {
      const midnightMs = endMs - next.minutesFromMidnight * MINUTE_MS;
      startMs = midnightMs;
      startLabel = 'Midnight';
    }
  } else {
    const passedBeforeNext = schedule.prayers.filter(
      (item) => Number.isFinite(item.timestampMs) && item.timestampMs <= nowMs && item.timestampMs < endMs
    );
    const previous = passedBeforeNext.length > 0 ? passedBeforeNext[passedBeforeNext.length - 1] : null;
    if (previous) {
      startMs = previous.timestampMs;
      startLabel = `${previous.name} ${previous.formattedTime}`;
    } else {
      startMs = endMs - next.minutesFromMidnight * MINUTE_MS;
      startLabel = 'Midnight';
    }
  }

  const spanMs = endMs - startMs;
  if (!Number.isFinite(spanMs) || spanMs <= 0) {
    return null;
  }
  const ratio = Math.min(1, Math.max(0, (nowMs - startMs) / spanMs));
  return {
    startLabel,
    endLabel: `${next.name} ${next.formattedTime}`,
    ratio
  };
}

function BellIcon({ muted }: { muted: boolean }) {
  if (muted) {
    return (
      <svg className="btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
        <path d="M8.7 3A6 6 0 0 1 18 8a21.3 21.3 0 0 0 .6 5" />
        <path d="M17 17H4a1 1 0 0 1-.8-1.6A12 12 0 0 0 6 8c0-1 .2-2 .7-2.9" />
        <path d="m2 2 20 20" />
      </svg>
    );
  }
  return (
    <svg className="btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
      <path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9" />
    </svg>
  );
}

function SpeakerIcon() {
  return (
    <svg className="btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M11 5 6 9H2v6h4l5 4V5Z" />
      <path d="M15.54 8.46a5 5 0 0 1 0 7.07" />
      <path d="M19.07 4.93a10 10 0 0 1 0 14.14" />
    </svg>
  );
}

function SunriseIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M12 2v4" />
      <path d="m4.93 10.93 1.41 1.41" />
      <path d="M2 18h20" />
      <path d="m19.07 10.93-1.41 1.41" />
      <path d="M16 18a4 4 0 0 0-8 0" />
    </svg>
  );
}

export function TodayView({
  settings,
  schedule,
  receivedAt,
  refresh,
  audio,
  voices,
  onToggleMute,
  onTestAdhan,
  onStopAudio
}: TodayViewProps) {
  const { secondsToNext, nowMinutes } = useLiveSchedule(schedule, receivedAt, refresh);
  const { snoozes, cancelSnooze } = useSnoozes();
  const tracker = useTracker(schedule.dateIso, schedule.dateIso);
  const trackerDisabled = tracker.loading || Boolean(tracker.loadError);
  const [qiblaOpen, setQiblaOpen] = useState(false);
  const next = schedule.nextPrayer;
  const rule = next ? settings.rules[next.id] : undefined;
  const voiceId = next?.id === 'fajr' ? settings.fajrVoiceId : settings.regularVoiceId;
  const voiceName = voices?.find((voice) => voice.id === voiceId)?.name ?? 'Voice not installed';
  const compass = schedule.qiblaCompass.replace(/^\d+(?:\.\d+)?°\s*/, '');
  const earlyAlert = !next
    ? null
    : next.isMuted
      ? 'Muted for today'
      : rule && rule.action === 'off'
        ? 'Alert off'
        : rule && rule.preReminderMinutes > 0
          ? `Early alert ${rule.preReminderMinutes} min before, at ${formatClock(
              next.minutesFromMidnight - rule.preReminderMinutes,
              settings.timeFormat
            )}`
          : 'No early alert';
  const progress = prayerWindowProgress(schedule, secondsToNext);
  const progressPct = progress ? Math.round(progress.ratio * 100) : 0;
  const obligatoryPrayers = schedule.prayers.filter((prayer) => prayer.id !== 'sunrise');
  const prayedCount = obligatoryPrayers.reduce((count, prayer) => {
    const mark = tracker.marks.get(trackerKey(schedule.dateIso, prayer.id));
    return count + (mark === 'on_time' || mark === 'late' ? 1 : 0);
  }, 0);

  return (
    <div className="screen today-screen">
      <section className="today-hero" aria-label="Next prayer" data-window={next?.id ?? 'complete'}>
        <div className="today-hero-top">
          <div>
            <div className="today-hero-eyebrow">
              {next && <span className="live-dot" aria-hidden="true" />}
              <p className="today-hero-label">
                {next ? `Next prayer at ${next.formattedTime}` : 'Today is complete'}
              </p>
            </div>
            <h1 className="today-hero-name">
              {next ? next.name : 'No more prayers today'}
              {next && settings.showArabicNames && (
                <span className="arabic" lang="ar" dir="rtl">
                  {next.arabicName}
                </span>
              )}
            </h1>
            <div className="today-hero-meta">
              {earlyAlert && <span className="numeric">{earlyAlert}</span>}
              <button type="button" className="btn qibla-chip numeric" onClick={() => setQiblaOpen(true)}>
                <svg
                  className="btn-icon qibla-chip-needle"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  style={{ transform: `rotate(${Math.round(schedule.qiblaDegrees)}deg)` }}
                  aria-hidden="true"
                >
                  <polygon points="12 3 16 19 12 15.5 8 19 12 3" fill="currentColor" stroke="none" />
                </svg>
                <span>
                  Qibla {Math.round(schedule.qiblaDegrees)}° {compass}
                </span>
              </button>
            </div>
          </div>
          {next && (
            <div className="today-hero-clock">
              <OdometerClock totalSeconds={secondsToNext} />
              <span className="today-hero-clock-caption">remaining</span>
            </div>
          )}
        </div>

        {progress && (
          <div
            className="prayer-progress"
            role="progressbar"
            aria-label="Time elapsed toward next prayer"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={progressPct}
            aria-valuetext={`${progressPct}% from ${progress.startLabel} to ${progress.endLabel}`}
          >
            <div className="prayer-progress-track" aria-hidden="true">
              <div
                className="prayer-progress-fill"
                style={{ width: `${Math.max(2, progressPct)}%` }}
              />
            </div>
            <div className="prayer-progress-labels">
              <span>{progress.startLabel}</span>
              <span className="prayer-progress-pct">{progressPct}%</span>
              <span>{progress.endLabel}</span>
            </div>
          </div>
        )}

        <div className="today-hero-actions">
          {audio.isPlaying ? (
            <button type="button" className="btn btn-pill btn-primary" onClick={onStopAudio}>
              <span className="eq-bars" aria-hidden="true">
                <span />
                <span />
                <span />
              </span>
              <span>Stop adhan</span>
            </button>
          ) : (
            <button type="button" className="btn btn-pill" onClick={() => onTestAdhan(next?.id ?? 'dhuhr')}>
              <SpeakerIcon />
              <span>Test adhan</span>
            </button>
          )}
          {next && (
            <button
              type="button"
              className={`btn btn-pill ${next.isMuted ? 'btn-accent-soft' : ''}`}
              onClick={() => onToggleMute(next.id)}
            >
              <BellIcon muted={next.isMuted} />
              <span>{next.isMuted ? `Unmute ${next.name}` : `Mute ${next.name}`}</span>
            </button>
          )}
          <p className="action-strip-summary">
            {voiceName} · {METHOD_LABELS[settings.method]}
          </p>
        </div>
      </section>

      <SnoozeBanner snoozes={snoozes} onCancel={cancelSnooze} />

      <section className="timetable-section" aria-label="Today's prayer schedule">
        <div className="timetable-section-head">
          <h2 className="timetable-section-title">Today&apos;s prayers</h2>
          {!trackerDisabled && (
            <span className="timetable-prayed-pill" data-complete={prayedCount === 5}>
              {prayedCount} / 5 prayed
            </span>
          )}
        </div>

        <div className="timetable-card">
          <ul className="timetable-list" aria-label="Today's prayer times">
            {schedule.prayers.map((prayer) => {
              const trackable = prayer.id !== 'sunrise';
              const mark = trackable ? tracker.marks.get(trackerKey(schedule.dateIso, prayer.id)) : undefined;
              const state = rowState(prayer);
              return (
                <li
                  key={prayer.id}
                  className="timetable-item"
                  data-next={prayer.isNext}
                  data-past={prayer.isPast}
                  data-muted={prayer.isMuted}
                >
                  {trackable ? (
                    <button
                      type="button"
                      className="timetable-check"
                      disabled={trackerDisabled}
                      aria-label={checkLabel(prayer.name, mark)}
                      onClick={() => tracker.cycleMark(schedule.dateIso, prayer.id)}
                    >
                      <PrayerCheckCircle status={mark} />
                    </button>
                  ) : (
                    <span className="timetable-check-spacer" aria-hidden="true">
                      <SunriseIcon />
                    </span>
                  )}
                  <button
                    type="button"
                    className="timetable-row"
                    data-next={prayer.isNext}
                    data-past={prayer.isPast}
                    data-muted={prayer.isMuted}
                    disabled={prayer.isPast}
                    aria-label={
                      prayer.isPast
                        ? `${prayer.name} at ${prayer.formattedTime}, passed today, mute not available`
                        : `${prayer.name} at ${prayer.formattedTime}, alert sound ${prayer.isMuted ? 'muted' : 'on'}`
                    }
                    onClick={() => onToggleMute(prayer.id)}
                  >
                    <span className="timetable-name">{prayer.name}</span>
                    <span className="arabic" lang="ar" dir="rtl">
                      {settings.showArabicNames ? prayer.arabicName : ''}
                    </span>
                    <span className="timetable-state" data-kind={state.kind}>
                      {state.kind === 'next' && <span className="live-dot" aria-hidden="true" />}
                      {state.label}
                    </span>
                    <span className="timetable-time">{prayer.formattedTime}</span>
                    <span className="timetable-bell" aria-hidden="true">
                      {!prayer.isPast && <BellIcon muted={prayer.isMuted} />}
                    </span>
                  </button>
                </li>
              );
            })}
          </ul>
        </div>

        {tracker.loadError || tracker.reloadFailed ? (
          <p className="field-error today-tracker-error" role="alert">
            Could not load today&apos;s prayer marks.{' '}
            <button type="button" className="btn btn-quiet today-tracker-retry" onClick={tracker.retryLoad}>
              Retry
            </button>
          </p>
        ) : tracker.failed ? (
          <p className="field-error today-tracker-error" role="alert">
            Could not save prayer mark. Tap a circle to try again.
          </p>
        ) : null}
      </section>

      <SolarArc schedule={schedule} nowMinutes={nowMinutes} timeFormat={settings.timeFormat} />

      <footer className="today-footer">
        <span className="numeric">
          {next ? `${next.name} in ${formatShortCountdown(secondsToNext)}` : 'All prayers complete for today'}
        </span>
        <span>Click an upcoming prayer to mute · click a circle to track</span>
      </footer>

      <QiblaModal
        open={qiblaOpen}
        onClose={() => setQiblaOpen(false)}
        schedule={schedule}
        location={settings.location}
      />
    </div>
  );
}
