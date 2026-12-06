import { useCallback, useEffect, useMemo, useState } from 'react';
import { ContextMenu, shouldBypassContextMenu } from '../components/ContextMenu';
import type { ContextMenuEntry } from '../components/ContextMenu';
import { OnboardingSheet } from '../components/OnboardingSheet';
import { TitleBar } from '../components/TitleBar';
import { useAudio, useSchedule, useSettings, useTheme, useVoices } from '../lib/hooks';
import { useTabShortcuts, useZoom } from '../lib/shortcuts';
import { TABS } from '../lib/tabs';
import type { TabId } from '../lib/tabs';
import { nida, onNavigate, onUpdateStatus, openExternalUrl } from '../lib/tauri';
import type { UpdateStatus } from '../types/nida';
import { AlertsView } from '../views/AlertsView';
import { CalendarView } from '../views/CalendarView';
import { LocationView } from '../views/LocationView';
import { TodayView } from '../views/TodayView';
import TrackerView from '../views/TrackerView';
import { VoicesView } from '../views/VoicesView';

const GITHUB_URL = 'https://github.com/Ahmadelmacho/nida';

function localDateIso(): string {
  const now = new Date();
  return [now.getFullYear(), String(now.getMonth() + 1).padStart(2, '0'), String(now.getDate()).padStart(2, '0')].join(
    '-'
  );
}

export function MainWindow() {
  const { schedule, receivedAt, error: scheduleError, refresh, toggleMute } = useSchedule();
  const { settings, error: settingsError, update, reload, sync } = useSettings(refresh);
  const { audio, error: audioError, preview, testAdhan, stop } = useAudio();
  const voicesState = useVoices(sync);
  const mode = useTheme(settings?.theme);
  const [tab, setTab] = useState<TabId>('today');
  const [autoUpdateStatus, setAutoUpdateStatus] = useState<UpdateStatus | null>(null);
  const [menu, setMenu] = useState({ open: false, x: 0, y: 0 });
  const { zoom, resetZoom } = useZoom('main');
  const settingsLoaded = settings !== null;
  const showOnboarding = settings !== null && !settings.onboarded;
  const showNav = settings !== null && !showOnboarding;

  useTabShortcuts(tab, setTab, !showOnboarding);

  useEffect(() => onNavigate((nextTab) => setTab(nextTab)), []);
  useEffect(() => onUpdateStatus((status) => setAutoUpdateStatus(status)), []);

  useEffect(() => {
    const handleContextMenu = (event: MouseEvent): void => {
      if (shouldBypassContextMenu(event.target)) {
        return;
      }
      event.preventDefault();
      setMenu({ open: true, x: event.clientX, y: event.clientY });
    };
    window.addEventListener('contextmenu', handleContextMenu);
    return () => window.removeEventListener('contextmenu', handleContextMenu);
  }, []);

  useEffect(() => {
    if (!settings?.autoCheckUpdates) {
      return;
    }
    let cancelled = false;
    nida
      .checkForUpdates()
      .then((status) => {
        if (!cancelled) {
          setAutoUpdateStatus(status);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [settingsLoaded]);

  const closeMenu = useCallback(() => {
    setMenu((current) => (current.open ? { ...current, open: false } : current));
  }, []);

  const toggleTheme = useCallback(() => {
    update({ theme: mode === 'dark' ? 'light' : 'dark' });
  }, [mode, update]);

  const triggerUpdateCheck = useCallback(() => {
    setTab('alerts');
    nida
      .checkForUpdates()
      .then(setAutoUpdateStatus)
      .catch(() => undefined);
  }, []);

  const problems = [settingsError, scheduleError, audioError, voicesState.voices ? voicesState.error : null].filter(
    (problem): problem is string => Boolean(problem)
  );
  const placeLabel = settings
    ? [settings.location.city, schedule?.hijriLabel].filter(Boolean).join(' · ')
    : '';
  const todayIso = schedule?.dateIso ?? localDateIso();

  const contextItems = useMemo<ContextMenuEntry[]>(() => {
    const entries: ContextMenuEntry[] = [];
    if (showNav) {
      entries.push(
        ...TABS.map<ContextMenuEntry>((item) => ({
          type: 'item',
          id: `nav-${item.id}`,
          label: item.label,
          active: tab === item.id,
          onSelect: () => setTab(item.id)
        })),
        { type: 'divider', id: 'div-actions' }
      );
    }
    entries.push(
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
        onSelect: toggleTheme
      }
    );
    if (Math.abs(zoom - 1) > 0.001) {
      entries.push({
        type: 'item',
        id: 'reset-zoom',
        label: 'Reset zoom (100%)',
        onSelect: resetZoom
      });
    }
    entries.push(
      { type: 'divider', id: 'div-meta' },
      { type: 'item', id: 'check-updates', label: 'Check for updates', onSelect: triggerUpdateCheck },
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
  }, [audio.isPlaying, mode, resetZoom, schedule?.nextPrayer?.id, showNav, stop, tab, testAdhan, toggleTheme, triggerUpdateCheck, zoom]);

  const renderView = () => {
    if (!settings) {
      return (
        <div className="screen">
          <div className="state-panel" role="status">
            <strong>{settingsError ? 'Your settings did not load' : 'Loading your settings'}</strong>
            {settingsError && (
              <button type="button" className="btn" onClick={reload}>
                Reload settings
              </button>
            )}
          </div>
        </div>
      );
    }
    if (showOnboarding) {
      return (
        <OnboardingSheet
          settings={settings}
          updateSettings={update}
          voices={voicesState.voices}
          audio={audio}
          onPreview={preview}
          onStop={stop}
        />
      );
    }
    if (tab === 'tracker') {
      return <TrackerView todayIso={todayIso} />;
    }
    if (tab === 'voices') {
      return (
        <VoicesView
          settings={settings}
          updateSettings={update}
          voicesState={voicesState}
          audio={audio}
          onPreview={preview}
          onStop={stop}
        />
      );
    }
    if (tab === 'alerts') {
      return <AlertsView settings={settings} updateSettings={update} autoUpdateStatus={autoUpdateStatus} />;
    }
    if (tab === 'calendar') {
      return (
        <CalendarView
          todayIso={todayIso}
          refreshKey={schedule ? schedule.prayers.map((prayer) => prayer.formattedTime).join('|') : ''}
        />
      );
    }
    if (tab === 'location') {
      return <LocationView settings={settings} updateSettings={update} schedule={schedule} />;
    }
    if (!schedule) {
      return (
        <div className="screen">
          <div className="state-panel" role="status">
            <strong>{scheduleError ? 'Prayer times did not load' : "Calculating today's prayer times"}</strong>
            {scheduleError && (
              <button type="button" className="btn" onClick={refresh}>
                Recalculate times
              </button>
            )}
          </div>
        </div>
      );
    }
    return (
      <TodayView
        settings={settings}
        schedule={schedule}
        receivedAt={receivedAt}
        refresh={refresh}
        audio={audio}
        voices={voicesState.voices}
        onToggleMute={toggleMute}
        onTestAdhan={testAdhan}
        onStopAudio={stop}
      />
    );
  };

  return (
    <div className="app-shell">
      <TitleBar
        tab={tab}
        onTabChange={setTab}
        showNav={showNav}
        placeLabel={placeLabel}
        mode={mode}
        onToggleTheme={toggleTheme}
      />
      <main className="app-main">
        {problems.length > 0 && (
          <div className="notice-stack" role="alert">
            {problems.map((problem) => (
              <p key={problem} className="notice notice-error">
                {problem}
              </p>
            ))}
          </div>
        )}
        <div key={showOnboarding ? 'onboarding' : tab}>{renderView()}</div>
      </main>
      <ContextMenu open={menu.open} x={menu.x} y={menu.y} items={contextItems} onClose={closeMenu} />
    </div>
  );
}
