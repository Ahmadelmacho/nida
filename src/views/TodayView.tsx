import { useState } from 'react';
import { OdometerClock } from '../components/OdometerClock';
import { QiblaModal } from '../components/QiblaModal';
import { SnoozeBanner } from '../components/SnoozeBanner';
import { SolarArc } from '../components/SolarArc';
import { METHOD_LABELS, formatClock, formatShortCountdown } from '../lib/format';
import { useLiveSchedule, useSnoozes, useTracker } from '../lib/hooks';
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

function rowState(prayer: PrayerEntry): string {
  if (prayer.isMuted) {
    return 'Muted';
  }
  if (prayer.isNext) {
    return 'Next';
  }
  return prayer.isPast ? 'Passed' : '';
}

function lookupMark(marks: unknown, dateIso: string, prayerId: PrayerId): PrayerMark | undefined {
  if (!marks) {
    return undefined;
  }
  const colonKey = `${dateIso}:${prayerId}`;
  const pipeKey = `${dateIso}|${prayerId}`;
  if (marks instanceof Map) {
    const value = marks.get(colonKey) ?? marks.get(pipeKey);
    return typeof value === 'string' ? (value as PrayerMark) : undefined;
  }
  if (typeof marks === 'object') {
    const record = marks as Record<string, unknown>;
    const direct = record[colonKey] ?? record[pipeKey];
    if (typeof direct === 'string') {
      return direct as PrayerMark;
    }
    const dayBucket = record[dateIso];
    if (dayBucket && typeof dayBucket === 'object') {
      const nested = (dayBucket as Record<string, unknown>)[prayerId];
      if (typeof nested === 'string') {
        return nested as PrayerMark;
      }
    }
  }
  return undefined;
}

function checkLabel(prayerName: string, mark: PrayerMark | undefined): string {
  return mark ? `${prayerName} marked ${MARK_LABELS[mark]}, click to change` : `Mark ${prayerName} prayer`;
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
  const earlyAlert =
    next && rule && rule.preReminderMinutes > 0
      ? `Early alert ${rule.preReminderMinutes} min before, at ${formatClock(
          next.minutesFromMidnight - rule.preReminderMinutes,
          settings.timeFormat
        )}`
      : 'No early alert';

  return (
    <div className="screen">
      <section className="today-hero" aria-label="Next prayer">
        <div>
          <p className="today-hero-label">{next ? `Next prayer at ${next.formattedTime}` : 'Today is complete'}</p>
          <h1 className="today-hero-name">
            {next ? next.name : 'No more prayers today'}
            {next && settings.showArabicNames && (
              <span className="arabic" lang="ar" dir="rtl">
                {next.arabicName}
              </span>
            )}
          </h1>
          <div className="today-hero-meta">
            <span className="numeric">{earlyAlert}</span>
            <button type="button" className="btn btn-quiet numeric" onClick={() => setQiblaOpen(true)}>
              Qibla {Math.round(schedule.qiblaDegrees)}° {compass}
            </button>
          </div>
        </div>
        {next && (
          <div className="today-hero-clock">
            <OdometerClock totalSeconds={secondsToNext} />
          </div>
        )}
      </section>

      <SolarArc schedule={schedule} nowMinutes={nowMinutes} timeFormat={settings.timeFormat} />

      <SnoozeBanner snoozes={snoozes} onCancel={cancelSnooze} />

      <div className="action-strip">
        {audio.isPlaying ? (
          <button type="button" className="btn btn-primary" onClick={onStopAudio}>
            Stop adhan
          </button>
        ) : (
          <button type="button" className="btn" onClick={() => onTestAdhan(next?.id ?? 'dhuhr')}>
            Test adhan
          </button>
        )}
        {next && (
          <button type="button" className="btn" onClick={() => onToggleMute(next.id)}>
            {next.isMuted ? `Unmute ${next.name}` : `Mute ${next.name}`}
          </button>
        )}
        <p className="action-strip-summary">
          {voiceName} · {METHOD_LABELS[settings.method]}
        </p>
      </div>

      <ul aria-label="Today's prayer times">
        {schedule.prayers.map((prayer) => {
          const trackable = prayer.id !== 'sunrise';
          const mark = trackable ? lookupMark(tracker.marks, schedule.dateIso, prayer.id) : undefined;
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
                <span className="timetable-check-spacer" aria-hidden="true" />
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
                <span className="timetable-state">{rowState(prayer)}</span>
                <span className="timetable-time">{prayer.formattedTime}</span>
              </button>
            </li>
          );
        })}
      </ul>

      {tracker.loadError ? (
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

      <footer className="today-footer">
        <span className="numeric">
          {next ? `${next.name} in ${formatShortCountdown(secondsToNext)}` : 'All prayers complete for today'}
        </span>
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
