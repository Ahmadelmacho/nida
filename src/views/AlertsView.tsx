import { useEffect, useState } from 'react';
import { ACTION_LABELS, PRAYER_IDS, PRAYER_NAMES, errorMessage } from '../lib/format';
import { nida, onUpdateStatus } from '../lib/tauri';
import type {
  AppSettings,
  PrayerAlertAction,
  PrayerId,
  PrayerNotificationRule,
  TimeFormat,
  UpdateStatus
} from '../types/nida';

interface AlertsViewProps {
  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;
  autoUpdateStatus: UpdateStatus | null;
}

type ToggleKey =
  | 'launchAtLogin'
  | 'startMinimized'
  | 'quietDuringFullscreen'
  | 'showArabicNames'
  | 'notificationsOnly'
  | 'autoCheckUpdates';

type UpdateCheck =
  | { phase: 'idle' }
  | { phase: 'checking' }
  | { phase: 'done'; status: UpdateStatus }
  | { phase: 'failed'; message: string };

const ACTION_IDS = Object.keys(ACTION_LABELS) as PrayerAlertAction[];
const EARLY_MINUTES = [0, 5, 10, 15, 20, 30, 45, 60];
const IQAMAH_MINUTES = [0, 5, 10, 15, 20, 25, 30, 45];
const OFFSET_LIMIT = 30;
const TEST_SENT_NOTE =
  'Notification requested. If nothing appeared, check Windows Focus Assist or Notifications settings.';

type TestNotice = { phase: 'idle' | 'sending' } | { phase: 'sent' | 'failed'; text: string };

const TOGGLES: { key: ToggleKey; label: string; help?: string }[] = [
  {
    key: 'notificationsOnly',
    label: 'System notifications instead of adhan',
    help: 'Send native Windows notifications with the system sound instead of playing adhan audio.'
  },
  { key: 'launchAtLogin', label: 'Launch at Windows sign-in' },
  { key: 'startMinimized', label: 'Start minimized in tray' },
  {
    key: 'quietDuringFullscreen',
    label: 'Quiet during fullscreen apps',
    help: 'Shows silent notification on Windows while gaming or presenting'
  },
  { key: 'showArabicNames', label: 'Show Arabic names' },
  { key: 'autoCheckUpdates', label: 'Auto-check updates' }
];

function withCurrent(base: number[], current: number): number[] {
  return base.includes(current) ? base : [...base, current].sort((first, second) => first - second);
}

function OffsetInput({
  id,
  label,
  value,
  onCommit
}: {
  id: string;
  label: string;
  value: number;
  onCommit: (value: number) => void;
}) {
  const [draft, setDraft] = useState(String(value));
  const parsed = Number(draft);
  const valid = draft.trim() !== '' && Number.isInteger(parsed) && Math.abs(parsed) <= OFFSET_LIMIT;

  useEffect(() => {
    setDraft(String(value));
  }, [value]);

  return (
    <input
      id={id}
      name={id}
      className="field-control offset-input"
      type="number"
      min={-OFFSET_LIMIT}
      max={OFFSET_LIMIT}
      step={1}
      aria-label={label}
      aria-invalid={!valid}
      value={draft}
      onChange={(event) => {
        const text = event.target.value;
        const next = Number(text);
        setDraft(text);
        if (text.trim() !== '' && Number.isInteger(next) && Math.abs(next) <= OFFSET_LIMIT) {
          onCommit(next);
        }
      }}
      onBlur={() => setDraft(String(value))}
    />
  );
}

function updateSummary(check: UpdateCheck): string {
  if (check.phase === 'checking') {
    return 'Checking for updates';
  }
  if (check.phase === 'failed') {
    return check.message;
  }
  if (check.phase === 'done') {
    const { available, currentVersion, latestVersion } = check.status;
    return available
      ? `Version ${latestVersion ?? 'newer'} is available. You have ${currentVersion}.`
      : `Nida ${currentVersion} is up to date.`;
  }
  return 'Updates have not been checked in this session.';
}

export function AlertsView({ settings, updateSettings, autoUpdateStatus }: AlertsViewProps) {
  const [check, setCheck] = useState<UpdateCheck>(() =>
    autoUpdateStatus ? { phase: 'done', status: autoUpdateStatus } : { phase: 'idle' }
  );
  const [install, setInstall] = useState({ busy: false, note: '', failed: false });
  const [testNotice, setTestNotice] = useState<TestNotice>({ phase: 'idle' });
  const updateStatus = check.phase === 'done' ? check.status : null;

  useEffect(() => {
    if (autoUpdateStatus) {
      setCheck({ phase: 'done', status: autoUpdateStatus });
    }
  }, [autoUpdateStatus]);

  useEffect(() => onUpdateStatus((status) => setCheck({ phase: 'done', status })), []);

  const updateRule = (prayerId: PrayerId, patch: Partial<PrayerNotificationRule>): void => {
    updateSettings({ rules: { ...settings.rules, [prayerId]: { ...settings.rules[prayerId], ...patch } } });
  };

  const checkForUpdates = (): void => {
    setCheck({ phase: 'checking' });
    nida
      .checkForUpdates()
      .then((status) => setCheck({ phase: 'done', status }))
      .catch((cause) =>
        setCheck({
          phase: 'failed',
          message: errorMessage(cause, 'The update check did not finish. Check your connection and try again.')
        })
      );
  };

  const sendTestNotification = (): void => {
    setTestNotice({ phase: 'sending' });
    nida
      .sendTestNotification()
      .then(() => setTestNotice({ phase: 'sent', text: TEST_SENT_NOTE }))
      .catch((cause) =>
        setTestNotice({
          phase: 'failed',
          text: errorMessage(
            cause,
            'The test notification was not sent. Turn on notifications for Nida in Windows Settings and try again.'
          )
        })
      );
  };

  const installUpdate = (): void => {
    setInstall({ busy: true, note: 'Installing the update', failed: false });
    nida
      .installUpdate()
      .then(() => setInstall({ busy: false, note: 'The update is installed. Restart Nida to use it.', failed: false }))
      .catch((cause) =>
        setInstall({
          busy: false,
          note: errorMessage(cause, 'The update was not installed. Check your connection and try again.'),
          failed: true
        })
      );
  };

  return (
    <div className="screen">
      <h1 className="screen-title">Alerts</h1>
      <p className="screen-lede">Set what happens at each prayer time, before it, and after it.</p>

      <div className="table-scroll-wrap">
        <table className="data-table">
          <thead>
            <tr>
              <th scope="col">Prayer</th>
              <th scope="col">At prayer time</th>
              <th scope="col">Early alert</th>
              <th scope="col">Iqamah</th>
              <th scope="col">Offset (min)</th>
              <th scope="col" className="cell-center">
                Dua after
              </th>
            </tr>
          </thead>
          <tbody>
            {PRAYER_IDS.map((prayerId) => {
              const rule = settings.rules[prayerId];
              const { name } = PRAYER_NAMES[prayerId];
              return (
                <tr key={prayerId}>
                  <th scope="row">{name}</th>
                  <td>
                    <select
                      id={`alert-${prayerId}-action`}
                      name={`alert-${prayerId}-action`}
                      className="field-control"
                      aria-label={`${name} at prayer time`}
                      value={rule.action}
                      onChange={(event) => updateRule(prayerId, { action: event.target.value as PrayerAlertAction })}
                    >
                      {ACTION_IDS.map((action) => (
                        <option key={action} value={action}>
                          {ACTION_LABELS[action]}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td>
                    <select
                      id={`alert-${prayerId}-early`}
                      name={`alert-${prayerId}-early`}
                      className="field-control"
                      aria-label={`${name} early alert`}
                      value={rule.preReminderMinutes}
                      onChange={(event) => updateRule(prayerId, { preReminderMinutes: Number(event.target.value) })}
                    >
                      {withCurrent(EARLY_MINUTES, rule.preReminderMinutes).map((minutes) => (
                        <option key={minutes} value={minutes}>
                          {minutes === 0 ? 'Off' : `${minutes} min before`}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td>
                    <select
                      id={`alert-${prayerId}-iqamah`}
                      name={`alert-${prayerId}-iqamah`}
                      className="field-control"
                      aria-label={`${name} iqamah`}
                      value={rule.iqamahMinutes}
                      onChange={(event) => updateRule(prayerId, { iqamahMinutes: Number(event.target.value) })}
                    >
                      {withCurrent(IQAMAH_MINUTES, rule.iqamahMinutes).map((minutes) => (
                        <option key={minutes} value={minutes}>
                          {minutes === 0 ? 'Off' : `${minutes} min after`}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td>
                    <OffsetInput
                      id={`alert-${prayerId}-offset`}
                      label={`${name} offset in minutes`}
                      value={rule.offsetMinutes}
                      onCommit={(offsetMinutes) => updateRule(prayerId, { offsetMinutes })}
                    />
                  </td>
                  <td className="cell-center">
                    <input
                      id={`alert-${prayerId}-dua`}
                      name={`alert-${prayerId}-dua`}
                      type="checkbox"
                      aria-label={`${name} dua after adhan`}
                      checked={rule.playDuaAfter}
                      onChange={(event) => updateRule(prayerId, { playDuaAfter: event.target.checked })}
                    />
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <h2 className="section-title">Preferences</h2>
      <div className="preferences">
        {TOGGLES.map(({ key, label, help }) => (
          <div key={key}>
            <label className="check-row">
              <input
                id={`preference-${key}`}
                name={key}
                type="checkbox"
                checked={settings[key]}
                aria-describedby={help ? `preference-${key}-help` : undefined}
                onChange={(event) => updateSettings({ [key]: event.target.checked })}
              />
              <span>{label}</span>
            </label>
            {help && (
              <p id={`preference-${key}-help`} className="check-help">
                {help}
              </p>
            )}
          </div>
        ))}
        <label className="check-row">
          <span>Time format</span>
          <select
            id="preference-time-format"
            name="timeFormat"
            className="field-control offset-input"
            value={settings.timeFormat}
            onChange={(event) => updateSettings({ timeFormat: event.target.value as TimeFormat })}
          >
            <option value="12h">12h</option>
            <option value="24h">24h</option>
          </select>
        </label>
      </div>

      <div className="update-row">
        <button type="button" className="btn" disabled={testNotice.phase === 'sending'} onClick={sendTestNotification}>
          Send test notification
        </button>
        {'text' in testNotice && (
          <p
            className={testNotice.phase === 'failed' ? 'field-error' : undefined}
            role={testNotice.phase === 'failed' ? 'alert' : 'status'}
          >
            {testNotice.text}
          </p>
        )}
      </div>

      <div className="update-row">
        <button type="button" className="btn" disabled={check.phase === 'checking'} onClick={checkForUpdates}>
          Check for updates
        </button>
        <p role="status">{updateSummary(check)}</p>
        {updateStatus?.available && (
          <button type="button" className="btn btn-primary" disabled={install.busy} onClick={installUpdate}>
            Install update
          </button>
        )}
        {install.note && (
          <p className={install.failed ? 'field-error' : undefined} role={install.failed ? 'alert' : 'status'}>
            {install.note}
          </p>
        )}
        {updateStatus?.notes && (
          <div className="update-notes">
            <strong>What is new</strong>
            <p>{updateStatus.notes}</p>
          </div>
        )}
      </div>
    </div>
  );
}
