import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ContextMenu, shouldBypassContextMenu } from '../components/ContextMenu';
import type { ContextMenuEntry } from '../components/ContextMenu';
import { OdometerClock } from '../components/OdometerClock';
import { SnoozeBanner } from '../components/SnoozeBanner';
import { useAudio, useLiveSchedule, useSchedule, useSettings, useSnoozes, useTheme, useTracker } from '../lib/hooks';
import { useZoom } from '../lib/shortcuts';
import { isTauri, nida, openExternalUrl } from '../lib/tauri';
import type { DaySchedule, PrayerEntry, PrayerMark } from '../types/nida';
import { PrayerCheckCircle } from '../views/TrackerView';

const GITHUB_URL = 'https://github.com/Ahmadelmacho/nida';

const MARK_LABELS: Record<PrayerMark, string> = {
  on_time: 'on time',
  late: 'late',
  missed: 'missed'
};

function trayPrayerLabel(prayer: PrayerEntry, mark: PrayerMark | undefined): string {
  const base = `${prayer.name} at ${prayer.formattedTime}${prayer.isMuted ? ', muted' : ''}`;
  return mark ? `${base}, marked ${MARK_LABELS[mark]}, click to change` : `Mark ${base}`;
}

function TrayPrayerList({
  schedule,
  scheduleStale,
  onRetrySchedule
}: {
  schedule: DaySchedule;
  scheduleStale: boolean;
  onRetrySchedule: () => void;
}) {
  const tracker = useTracker(schedule.dateIso, schedule.dateIso, schedule);
  const trackerDisabled = scheduleStale || tracker.loading || Boolean(tracker.loadError);

  useEffect(() => {
    window.addEventListener('focus', tracker.retryLoad);
    return () => window.removeEventListener('focus', tracker.retryLoad);
  }, [tracker.retryLoad]);

  return (
    <>
      <ul className="tray-list" aria-label="Today's prayers">
        {schedule.prayers
          .filter((prayer) => prayer.id !== 'sunrise')
          .map((prayer) => {
            const mark = tracker.markFor(schedule.dateIso, prayer.id);
            return (
              <li
                key={prayer.id}
                className="tray-row"
                data-next={prayer.isNext}
                data-past={prayer.isPast}
                data-muted={prayer.isMuted}
              >
                <button
                  type="button"
                  className="tray-row-btn"
                  disabled={trackerDisabled}
                  aria-label={trayPrayerLabel(prayer, mark)}
                  onClick={() => tracker.cycleMark(schedule.dateIso, prayer.id)}
                >
                  <PrayerCheckCircle status={mark} size={18} />
                  <span className="tray-row-name">
                    {prayer.name}
                    {prayer.isMuted ? ', muted' : ''}
                  </span>
                  <span className="tray-row-time">{prayer.formattedTime}</span>
                </button>
              </li>
            );
          })}
      </ul>
      {tracker.loadError || tracker.reloadFailed ? (
        <p className="field-error tray-tracker-error" role="alert">
          Could not load marks.{' '}
          <button type="button" className="btn btn-quiet tray-tracker-retry" onClick={tracker.retryLoad}>
            Retry
          </button>
        </p>
      ) : tracker.failed ? (
        <p className="field-error tray-tracker-error" role="alert">
          Could not save prayer mark. Click to try again.
        </p>
      ) : scheduleStale ? (
        <p className="field-error tray-tracker-error" role="status">
          Updating prayer schedule.{' '}
          <button type="button" className="btn btn-quiet tray-tracker-retry" onClick={onRetrySchedule}>
            Retry
          </button>
        </p>
      ) : null}
    </>
  );
}

const hideTray = (): void => {
  nida.hideTrayWindow().catch(() => undefined);
};

export function TrayPopoverWindow() {
  const { schedule, receivedAt, error, refresh, toggleMute } = useSchedule();
  const { settings, update } = useSettings();
  const { audio, testAdhan, stop } = useAudio();
  const { snoozes, cancelSnooze } = useSnoozes();
  const { secondsToNext } = useLiveSchedule(schedule, receivedAt);
  const mode = useTheme(settings?.theme);
  const { zoom, resetZoom } = useZoom('tray');
  const [menu, setMenu] = useState({ open: false, x: 0, y: 0 });
  const [scheduleRefreshing, setScheduleRefreshing] = useState(false);
  const refreshSeqRef = useRef(0);

  const refreshOnFocus = useCallback(() => {
    const seq = ++refreshSeqRef.current;
    setScheduleRefreshing(true);
    refresh().finally(() => {
      if (seq === refreshSeqRef.current) {
        setScheduleRefreshing(false);
      }
    });
  }, [refresh]);

  const closeMenu = useCallback(() => {
    setMenu((current) => (current.open ? { ...current, open: false } : current));
  }, []);

  useEffect(() => {
    const handleKey = (event: KeyboardEvent): void => {
      if (event.key === 'Escape' && !menu.open) {
        hideTray();
      }
    };
    const handleContextMenu = (event: MouseEvent): void => {
      if (shouldBypassContextMenu(event.target)) {
        return;
      }
      event.preventDefault();
      setMenu({ open: true, x: event.clientX, y: event.clientY });
    };
    window.addEventListener('keydown', handleKey);
    window.addEventListener('contextmenu', handleContextMenu);
    window.addEventListener('focus', refreshOnFocus);
    if (!isTauri()) {
      window.addEventListener('blur', hideTray);
    }
    return () => {
      window.removeEventListener('keydown', handleKey);
      window.removeEventListener('contextmenu', handleContextMenu);
      window.removeEventListener('focus', refreshOnFocus);
      window.removeEventListener('blur', hideTray);
    };
  }, [menu.open, refreshOnFocus]);

  const openMain = useCallback((): void => {
    nida
      .openMainWindow()
      .then(hideTray)
      .catch(() => undefined);
  }, []);

  const contextItems = useMemo<ContextMenuEntry[]>(() => {
    const entries: ContextMenuEntry[] = [
      { type: 'item', id: 'open-nida', label: 'Open Nida', onSelect: openMain },
      audio.isPlaying
        ? { type: 'item', id: 'stop-adhan', label: 'Stop adhan', onSelect: stop }
        : {
            type: 'item',
            id: 'test-adhan',
            label: 'Test adhan',
            onSelect: () => testAdhan(schedule?.nextPrayer?.id ?? 'dhuhr')
          },
      {
        type: 'item',
        id: 'toggle-theme',
        label: mode === 'dark' ? 'Switch to Light' : 'Switch to Dark',
        onSelect: () => update({ theme: mode === 'dark' ? 'light' : 'dark' })
      }
    ];
    if (Math.abs(zoom - 1) > 0.001) {
      entries.push({
        type: 'item',
        id: 'reset-zoom',
        label: 'Reset zoom (100%)',
        onSelect: resetZoom
      });
    }
    entries.push(
      { type: 'divider', id: 'div-about' },
      {
        type: 'item',
        id: 'about-github',
        label: 'About Nida (GitHub)',
        onSelect: () => {
          openExternalUrl(GITHUB_URL).catch(() => undefined);
        }
      }
    );
    return entries;
  }, [audio.isPlaying, mode, openMain, resetZoom, schedule?.nextPrayer?.id, stop, testAdhan, update, zoom]);

  if (!schedule) {
    return (
      <main className="tray">
        <div className="tray-head" role="status">
          <p className="tray-head-name">{error ? 'Prayer times did not load' : "Calculating today's times"}</p>
        </div>
        <SnoozeBanner snoozes={snoozes} onCancel={cancelSnooze} compact />
        <div className="tray-list" />
        <div className="tray-actions">
          {error && (
            <button type="button" className="btn" onClick={refresh}>
              Recalculate times
            </button>
          )}
          <button type="button" className="btn" onClick={openMain}>
            Open Nida
          </button>
        </div>
        <ContextMenu open={menu.open} x={menu.x} y={menu.y} items={contextItems} onClose={closeMenu} />
      </main>
    );
  }

  const next = schedule.nextPrayer;
  const showArabic = settings?.showArabicNames ?? true;

  return (
    <main className="tray">
      <header className="tray-head">
        <p className="tray-head-name">
          <span>{next ? next.name : 'No more prayers today'}</span>
          {next && showArabic && (
            <span className="arabic" lang="ar" dir="rtl">
              {next.arabicName}
            </span>
          )}
        </p>
        {next && (
          <p className="tray-head-foot">
            <OdometerClock totalSeconds={secondsToNext} size="compact" />
            <span className="numeric">at {next.formattedTime}</span>
          </p>
        )}
      </header>

      <SnoozeBanner snoozes={snoozes} onCancel={cancelSnooze} compact />

      <TrayPrayerList
        schedule={schedule}
        scheduleStale={scheduleRefreshing || Boolean(error)}
        onRetrySchedule={refreshOnFocus}
      />

      <div className="tray-actions">
        {audio.isPlaying ? (
          <button type="button" className="btn btn-primary" onClick={stop}>
            Stop adhan
          </button>
        ) : next && (
          <button
            type="button"
            className={`btn ${next.isMuted ? 'btn-accent-soft' : ''}`}
            disabled={scheduleRefreshing || Boolean(error)}
            onClick={() => toggleMute(next.id)}
          >
            {next.isMuted ? 'Unmute' : 'Mute'} {next.name}
          </button>
        )}
        <button type="button" className="btn" onClick={openMain}>
          Open Nida
        </button>
      </div>
      <ContextMenu open={menu.open} x={menu.x} y={menu.y} items={contextItems} onClose={closeMenu} />
    </main>
  );
}
