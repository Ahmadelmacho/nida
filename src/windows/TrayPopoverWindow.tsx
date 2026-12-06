import { useCallback, useEffect, useMemo, useState } from 'react';
import { ContextMenu, shouldBypassContextMenu } from '../components/ContextMenu';
import type { ContextMenuEntry } from '../components/ContextMenu';
import { OdometerClock } from '../components/OdometerClock';
import { SnoozeBanner } from '../components/SnoozeBanner';
import { useAudio, useLiveSchedule, useSchedule, useSettings, useSnoozes, useTheme } from '../lib/hooks';
import { useZoom } from '../lib/shortcuts';
import { isTauri, nida, openExternalUrl } from '../lib/tauri';

const GITHUB_URL = 'https://github.com/Ahmadelmacho/nida';

const hideTray = (): void => {
  nida.hideTrayWindow().catch(() => undefined);
};

export function TrayPopoverWindow() {
  const { schedule, receivedAt, error, refresh } = useSchedule();
  const { settings, update } = useSettings();
  const { audio, testAdhan, stop } = useAudio();
  const { snoozes, cancelSnooze } = useSnoozes();
  const { secondsToNext } = useLiveSchedule(schedule, receivedAt, refresh);
  const mode = useTheme(settings?.theme);
  const { zoom, resetZoom } = useZoom('tray');
  const [menu, setMenu] = useState({ open: false, x: 0, y: 0 });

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
    window.addEventListener('focus', refresh);
    if (!isTauri()) {
      window.addEventListener('blur', hideTray);
    }
    return () => {
      window.removeEventListener('keydown', handleKey);
      window.removeEventListener('contextmenu', handleContextMenu);
      window.removeEventListener('focus', refresh);
      window.removeEventListener('blur', hideTray);
    };
  }, [menu.open, refresh]);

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

      <ul className="tray-list" aria-label="Today's prayers">
        {schedule.prayers
          .filter((prayer) => prayer.id !== 'sunrise')
          .map((prayer) => (
            <li
              key={prayer.id}
              className="tray-row"
              data-next={prayer.isNext}
              data-past={prayer.isPast}
              data-muted={prayer.isMuted}
            >
              <span className="tray-row-name">
                {prayer.name}
                {prayer.isMuted ? ', muted' : ''}
              </span>
              <span className="tray-row-time">{prayer.formattedTime}</span>
            </li>
          ))}
      </ul>

      <div className="tray-actions">
        {audio.isPlaying && (
          <button type="button" className="btn btn-primary" onClick={stop}>
            Stop adhan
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
