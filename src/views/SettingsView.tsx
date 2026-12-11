import type { VoicesState } from '../lib/hooks';
import type { SettingsSectionId } from '../lib/tabs';
import { openExternalUrl } from '../lib/tauri';
import { ReleaseNotesList } from '../components/UpdateModal';
import { formatBytes, formatProgressLabel, parseReleaseNotes, updateSummary } from '../lib/updates';
import type { UpdateCheck, UpdateInstallState } from '../lib/updates';
import type { AppSettings, AudioPlaybackState, DaySchedule, SyncStatePayload } from '../types/nida';
import { AlertsView } from './AlertsView';
import { LocationView } from './LocationView';
import { VoicesView } from './VoicesView';

const GITHUB_URL = 'https://github.com/Ahmadelmacho/nida';
const PRIVACY_URL = 'https://nida-sync.buhmeed.com/privacy';

const SECTIONS: { id: SettingsSectionId; label: string }[] = [
  { id: 'general', label: 'Alerts & General' },
  { id: 'location', label: 'Location' },
  { id: 'voices', label: 'Voices' },
  { id: 'updates', label: 'Updates & About' }
];

interface SettingsViewProps {
  section: SettingsSectionId;
  onSectionChange: (section: SettingsSectionId) => void;
  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;
  schedule: DaySchedule | null;
  voicesState: VoicesState;
  audio: AudioPlaybackState;
  onPreview: (voiceId: string) => void;
  onStop: () => void;
  syncState: SyncStatePayload;
  onOpenAccount: () => void;
  updateCheck: UpdateCheck;
  updateInstall: UpdateInstallState;
  onCheckUpdates: () => void;
  onInstallUpdate: () => void;
  onRestartApp: () => void;
}

function syncSummary(syncState: SyncStatePayload): string {
  if (!syncState.signedIn || !syncState.user) {
    return 'Sync tracked prayers and preferences across Windows and Android.';
  }
  switch (syncState.status) {
    case 'live':
      return syncState.pendingCount > 0 ? `Live · syncing ${syncState.pendingCount} pending` : 'Live · synced across devices';
    case 'syncing':
      return 'Syncing…';
    case 'connecting':
      return 'Connecting…';
    case 'offline':
      return syncState.pendingCount > 0
        ? `Offline · ${syncState.pendingCount} queued locally`
        : 'Offline · saved locally';
    case 'error':
      return syncState.error || 'Sync paused';
    default:
      return 'Signed in';
  }
}

export function SettingsView({
  section,
  onSectionChange,
  settings,
  updateSettings,
  schedule,
  voicesState,
  audio,
  onPreview,
  onStop,
  syncState,
  onOpenAccount,
  updateCheck,
  updateInstall,
  onCheckUpdates,
  onInstallUpdate,
  onRestartApp
}: SettingsViewProps) {
  const updateStatus = updateCheck.phase === 'done' ? updateCheck.status : null;

  return (
    <div className="screen">
      <div className="settings-head">
        <div>
          <h1 className="screen-title">Settings</h1>
          <p className="screen-lede">Manage your account sync, prayer alerts, location, voices, and updates.</p>
        </div>
      </div>

      <section className="settings-account-card" aria-label="Account and sync">
        <div className="settings-account-info">
          <div className="settings-account-title">
            <span className={`sync-dot sync-dot-${syncState.status}`} aria-hidden="true" />
            <strong>
              {syncState.signedIn && syncState.user
                ? syncState.user.name || syncState.user.email
                : 'Nida Sync'}
            </strong>
            {syncState.signedIn && syncState.user?.name && (
              <span className="muted-text settings-account-email">{syncState.user.email}</span>
            )}
          </div>
          <p className="muted-text settings-account-meta">{syncSummary(syncState)}</p>
        </div>
        <button type="button" className="btn" onClick={onOpenAccount}>
          {syncState.signedIn ? 'Manage sync' : 'Sign in'}
        </button>
      </section>

      <div className="settings-tabs" role="group" aria-label="Settings sections">
        {SECTIONS.map((item) => (
          <button
            key={item.id}
            type="button"
            className="settings-tab"
            aria-pressed={section === item.id}
            onClick={() => onSectionChange(item.id)}
          >
            {item.label}
          </button>
        ))}
      </div>

      <div className="settings-panel" key={section}>
        {section === 'general' && (
          <AlertsView settings={settings} updateSettings={updateSettings} embedded />
        )}
        {section === 'location' && (
          <LocationView settings={settings} updateSettings={updateSettings} schedule={schedule} embedded />
        )}
        {section === 'voices' && (
          <VoicesView
            settings={settings}
            updateSettings={updateSettings}
            voicesState={voicesState}
            audio={audio}
            onPreview={onPreview}
            onStop={onStop}
            embedded
          />
        )}
        {section === 'updates' && (
          <div className="settings-updates">
            <p className="screen-lede">Keep Nida up to date on this PC and review project links.</p>

            <div className="settings-card">
              <div className="settings-update-head">
                <div className="settings-update-version">
                  <strong>Nida v{updateStatus?.currentVersion ?? '0.2.4'}</strong>
                  {updateCheck.phase === 'done' && (
                    <span
                      className={
                        updateStatus?.available ? 'update-badge update-badge-available' : 'update-badge update-badge-ok'
                      }
                    >
                      {updateStatus?.available
                        ? `v${updateStatus.latestVersion ?? 'new'} available`
                        : 'Up to date'}
                    </span>
                  )}
                </div>
                {updateStatus?.available && updateStatus.assetSizeBytes && (
                  <span className="muted-text numeric">{formatBytes(updateStatus.assetSizeBytes)}</span>
                )}
              </div>

              <div className="settings-update-actions">
                <button
                  type="button"
                  className="btn"
                  disabled={updateCheck.phase === 'checking' || updateInstall.busy}
                  onClick={onCheckUpdates}
                >
                  {updateCheck.phase === 'checking' ? 'Checking…' : 'Check for updates'}
                </button>
                {updateInstall.installed && updateInstall.restartRequired ? (
                  <button type="button" className="btn btn-primary" onClick={onRestartApp}>
                    Restart Nida now
                  </button>
                ) : updateStatus?.available && !updateInstall.installed ? (
                  <button
                    type="button"
                    className="btn btn-primary"
                    disabled={updateInstall.busy}
                    onClick={onInstallUpdate}
                  >
                    {updateInstall.busy ? 'Updating…' : 'Download & install'}
                  </button>
                ) : null}
              </div>

              {updateInstall.busy && (
                <div className="update-progress-box" role="status" aria-live="polite">
                  <div className="update-progress-track" aria-hidden="true">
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
                  <p className="muted-text numeric">{formatProgressLabel(updateInstall.progress)}</p>
                </div>
              )}

              <p
                className={updateCheck.phase === 'failed' ? 'field-error' : 'muted-text'}
                role={updateCheck.phase === 'failed' ? 'alert' : 'status'}
              >
                {updateSummary(updateCheck)}
              </p>

              {!updateInstall.busy && updateInstall.note && (
                <p
                  className={updateInstall.failed ? 'field-error' : undefined}
                  role={updateInstall.failed ? 'alert' : 'status'}
                >
                  {updateInstall.note}
                </p>
              )}

              {parseReleaseNotes(updateStatus?.notes).length > 0 && (
                <div className="update-notes">
                  <strong className="update-notes-heading">
                    {updateStatus?.available ? 'What is new' : 'Update details'}
                  </strong>
                  <ReleaseNotesList notes={updateStatus?.notes} />
                </div>
              )}

              <label className="check-row">
                <input
                  id="updates-auto-check"
                  name="autoCheckUpdates"
                  type="checkbox"
                  checked={settings.autoCheckUpdates}
                  onChange={(event) => updateSettings({ autoCheckUpdates: event.target.checked })}
                />
                <span>Check for updates automatically when Nida opens</span>
              </label>
            </div>

            <div className="settings-about-links">
              <button
                type="button"
                className="btn btn-quiet"
                onClick={() => openExternalUrl(GITHUB_URL).catch(() => undefined)}
              >
                GitHub repository
              </button>
              <button
                type="button"
                className="btn btn-quiet"
                onClick={() => openExternalUrl(PRIVACY_URL).catch(() => undefined)}
              >
                Privacy policy
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
