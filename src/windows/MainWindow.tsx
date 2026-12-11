import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AccountModal } from '../components/AccountModal';
import { ContextMenu, shouldBypassContextMenu } from '../components/ContextMenu';
import type { ContextMenuEntry } from '../components/ContextMenu';
import { OnboardingSheet } from '../components/OnboardingSheet';
import { TitleBar } from '../components/TitleBar';
import { UpdateModal } from '../components/UpdateModal';
import { errorMessage } from '../lib/format';
import { useAudio, useSchedule, useSettings, useSync, useTheme, useVoices } from '../lib/hooks';
import { useTabShortcuts, useZoom } from '../lib/shortcuts';
import { TABS, resolveNavigationTarget } from '../lib/tabs';
import type { SettingsSectionId, TabId } from '../lib/tabs';
import { nida, onNavigate, onUpdateProgress, onUpdateStatus, openExternalUrl } from '../lib/tauri';
import { IDLE_UPDATE_INSTALL, formatProgressLabel, formatReleaseHighlight, updateSummary } from '../lib/updates';
import type { UpdateCheck, UpdateInstallState } from '../lib/updates';
import { CalendarView } from '../views/CalendarView';
import { SettingsView } from '../views/SettingsView';
import { TodayView } from '../views/TodayView';
import TrackerView from '../views/TrackerView';

const GITHUB_URL = 'https://github.com/Ahmadelmacho/nida';
const TOAST_AUTO_DISMISS_MS = 6000;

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
  const syncController = useSync();
  const mode = useTheme(settings?.theme);
  const [tab, setTab] = useState<TabId>('today');
  const [settingsSection, setSettingsSection] = useState<SettingsSectionId>('general');
  const [accountOpen, setAccountOpen] = useState(false);
  const [updateModalOpen, setUpdateModalOpen] = useState(false);
  const [updateCheck, setUpdateCheck] = useState<UpdateCheck>({ phase: 'idle' });
  const [updateInstall, setUpdateInstall] = useState<UpdateInstallState>(IDLE_UPDATE_INSTALL);
  const [updateToastOpen, setUpdateToastOpen] = useState(false);
  const [toastFocused, setToastFocused] = useState(false);
  const checkSeqRef = useRef(0);
  const installBusyRef = useRef(false);
  const [menu, setMenu] = useState({ open: false, x: 0, y: 0 });
  const { zoom, resetZoom } = useZoom('main');
  const settingsLoaded = settings !== null;
  const showOnboarding = settings !== null && !settings.onboarded;
  const showNav = settings !== null && !showOnboarding;

  useTabShortcuts(tab, setTab, !showOnboarding && !accountOpen && !updateModalOpen && !menu.open);

  useEffect(
    () =>
      onNavigate((target) => {
        const destination = resolveNavigationTarget(target);
        setTab(destination.tab);
        if (destination.settingsSection) {
          setSettingsSection(destination.settingsSection);
        }
      }),
    []
  );

  useEffect(
    () =>
      onUpdateStatus((status) => {
        checkSeqRef.current += 1;
        setUpdateCheck({ phase: 'done', status });
        if (!installBusyRef.current) {
          setUpdateInstall(IDLE_UPDATE_INSTALL);
        }
        setUpdateToastOpen(true);
      }),
    []
  );

  useEffect(
    () =>
      onUpdateProgress((progress) => {
        setUpdateInstall((current) =>
          current.busy ? { ...current, progress, note: formatProgressLabel(progress) } : current
        );
      }),
    []
  );

  useEffect(() => {
    if (
      !updateToastOpen ||
      toastFocused ||
      updateCheck.phase !== 'done' ||
      updateCheck.status.available ||
      updateInstall.busy
    ) {
      return;
    }
    let timer: number | undefined;
    const arm = (): void => {
      if (document.hidden) {
        return;
      }
      window.clearTimeout(timer);
      timer = window.setTimeout(() => setUpdateToastOpen(false), TOAST_AUTO_DISMISS_MS);
    };
    const onVisibility = (): void => {
      if (document.hidden) {
        window.clearTimeout(timer);
      } else {
        arm();
      }
    };
    arm();
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [toastFocused, updateCheck, updateInstall.busy, updateToastOpen]);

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
    if (!settings?.autoCheckUpdates || installBusyRef.current) {
      return;
    }
    let cancelled = false;
    const seq = ++checkSeqRef.current;
    nida
      .checkForUpdates()
      .then((status) => {
        if (!cancelled && seq === checkSeqRef.current) {
          setUpdateCheck({ phase: 'done', status });
          if (!installBusyRef.current) {
            setUpdateInstall(IDLE_UPDATE_INSTALL);
          }
          if (status.available) {
            setUpdateToastOpen(true);
          }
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

  const checkForUpdates = useCallback((showToast: boolean) => {
    if (installBusyRef.current) {
      if (showToast) {
        setUpdateToastOpen(true);
      }
      return;
    }
    const seq = ++checkSeqRef.current;
    setUpdateCheck({ phase: 'checking' });
    setUpdateInstall(IDLE_UPDATE_INSTALL);
    if (showToast) {
      setUpdateToastOpen(true);
    }
    nida
      .checkForUpdates()
      .then((status) => {
        if (seq === checkSeqRef.current) {
          setUpdateCheck({ phase: 'done', status });
        }
      })
      .catch((cause) => {
        if (seq === checkSeqRef.current) {
          setUpdateCheck({
            phase: 'failed',
            message: errorMessage(cause, 'The update check did not finish. Check your connection and try again.')
          });
        }
      });
  }, []);

  const triggerUpdateCheck = useCallback(() => {
    checkForUpdates(true);
  }, [checkForUpdates]);

  const installUpdate = useCallback(() => {
    if (installBusyRef.current) {
      return;
    }
    installBusyRef.current = true;
    setUpdateInstall({
      busy: true,
      installed: false,
      restartRequired: false,
      note: 'Downloading update…',
      failed: false,
      progress: { phase: 'downloading', downloadedBytes: 0, totalBytes: null, percent: null }
    });
    nida
      .installUpdate()
      .then((outcome) => {
        installBusyRef.current = false;
        const launched = outcome?.mode === 'installer_launched';
        setUpdateInstall({
          busy: false,
          installed: true,
          restartRequired: !launched,
          note: launched
            ? 'Installer opened. Follow the prompt to finish updating.'
            : 'The update is installed. Restart Nida to use it.',
          failed: false,
          progress: null
        });
      })
      .catch((cause) => {
        installBusyRef.current = false;
        setUpdateInstall({
          busy: false,
          installed: false,
          restartRequired: false,
          note: errorMessage(cause, 'The update was not installed. Check your connection and try again.'),
          failed: true,
          progress: null
        });
      });
  }, []);

  const restartApp = useCallback(() => {
    nida.restartApp().catch(() => undefined);
  }, []);

  const problems = [settingsError, scheduleError, audioError, voicesState.voices ? voicesState.error : null].filter(
    (problem): problem is string => Boolean(problem)
  );
  const placeLabel = settings
    ? [settings.location.city, schedule?.hijriLabel].filter(Boolean).join(' · ')
    : '';
  const todayIso = schedule?.dateIso ?? localDateIso();
  const updateStatus = updateCheck.phase === 'done' ? updateCheck.status : null;
  const updateHighlight = useMemo(() => formatReleaseHighlight(updateStatus?.notes), [updateStatus?.notes]);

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
      {
        type: 'item',
        id: 'open-account',
        label: syncController.syncState.signedIn ? 'Account & Sync' : 'Sign in to Sync',
        onSelect: () => setAccountOpen(true)
      },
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
  }, [
    audio.isPlaying,
    mode,
    resetZoom,
    schedule?.nextPrayer?.id,
    showNav,
    stop,
    syncController.syncState.signedIn,
    tab,
    testAdhan,
    toggleTheme,
    triggerUpdateCheck,
    zoom
  ]);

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
          onOpenAccount={() => setAccountOpen(true)}
        />
      );
    }
    if (tab === 'tracker') {
      return <TrackerView todayIso={todayIso} />;
    }
    if (tab === 'calendar') {
      return (
        <CalendarView
          todayIso={todayIso}
          refreshKey={schedule ? schedule.prayers.map((prayer) => prayer.formattedTime).join('|') : ''}
        />
      );
    }
    if (tab === 'settings') {
      return (
        <SettingsView
          section={settingsSection}
          onSectionChange={setSettingsSection}
          settings={settings}
          updateSettings={update}
          schedule={schedule}
          voicesState={voicesState}
          audio={audio}
          onPreview={preview}
          onStop={stop}
          syncState={syncController.syncState}
          onOpenAccount={() => setAccountOpen(true)}
          updateCheck={updateCheck}
          updateInstall={updateInstall}
          onCheckUpdates={() => checkForUpdates(false)}
          onInstallUpdate={installUpdate}
          onRestartApp={restartApp}
        />
      );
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
        syncState={syncController.syncState}
        onOpenAccount={() => setAccountOpen(true)}
        availableUpdateVersion={updateStatus?.available ? updateStatus.latestVersion ?? 'new' : null}
        onOpenUpdate={() => {
          setUpdateModalOpen(true);
          setUpdateToastOpen(false);
        }}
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
      {updateToastOpen && (
        <aside
          className="update-toast"
          aria-label="Update status"
          onFocus={() => setToastFocused(true)}
          onBlur={(event) => {
            if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
              setToastFocused(false);
            }
          }}
        >
          <div className="update-toast-copy" role="status" aria-live="polite">
            {updateCheck.phase === 'failed' || updateInstall.failed ? (
              <strong role="alert" className="field-error">
                {updateInstall.note || updateSummary(updateCheck)}
              </strong>
            ) : (
              <strong>{updateInstall.note || updateSummary(updateCheck)}</strong>
            )}
            {updateInstall.busy && (
              <div className="update-progress-track update-toast-progress" aria-hidden="true">
                <div
                  className={
                    updateInstall.progress?.percent == null
                      ? 'update-progress-fill update-progress-indeterminate'
                      : 'update-progress-fill'
                  }
                  style={
                    updateInstall.progress?.percent == null
                      ? undefined
                      : { width: `${updateInstall.progress.percent}%` }
                  }
                />
              </div>
            )}
            {!updateInstall.note && updateHighlight && (
              <p className="muted-text update-toast-sub">{updateHighlight}</p>
            )}
          </div>
          <div className="update-toast-actions">
            {updateInstall.installed && updateInstall.restartRequired ? (
              <button type="button" className="btn btn-primary" onClick={restartApp}>
                Restart now
              </button>
            ) : updateStatus?.available && !updateInstall.installed ? (
              <button
                type="button"
                className="btn btn-primary"
                disabled={updateInstall.busy}
                onClick={installUpdate}
              >
                {updateInstall.busy ? 'Updating…' : 'Install'}
              </button>
            ) : null}
            {updateStatus?.available && (
              <button
                type="button"
                className="btn btn-quiet"
                onClick={() => {
                  setUpdateModalOpen(true);
                  setUpdateToastOpen(false);
                }}
              >
                Details
              </button>
            )}
            {updateCheck.phase === 'failed' && !updateInstall.busy && (
              <button type="button" className="btn btn-quiet" onClick={triggerUpdateCheck}>
                Retry
              </button>
            )}
            <button
              type="button"
              className="btn btn-quiet"
              aria-label="Dismiss update notification"
              onClick={() => setUpdateToastOpen(false)}
            >
              Dismiss
            </button>
          </div>
        </aside>
      )}
      <ContextMenu open={menu.open} x={menu.x} y={menu.y} items={contextItems} onClose={closeMenu} />
      <AccountModal open={accountOpen} onClose={() => setAccountOpen(false)} sync={syncController} />
      <UpdateModal
        open={updateModalOpen}
        onClose={() => setUpdateModalOpen(false)}
        status={updateStatus}
        install={updateInstall}
        onInstall={installUpdate}
        onRestart={restartApp}
      />
    </div>
  );
}
