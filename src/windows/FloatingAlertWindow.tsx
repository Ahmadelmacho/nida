import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { errorMessage, formatDuration } from '../lib/format';
import { useAudio, useAudioProgress, useSettings, useTheme } from '../lib/hooks';
import { nida, onNidaEvent } from '../lib/tauri';
import type { ActiveAlertPayload } from '../types/nida';

const SNOOZE_MINUTES = 5;
const DUA_ARABIC =
  'اللهم رب هذه الدعوة التامة، والصلاة القائمة، آت محمدا الوسيلة والفضيلة، وابعثه مقاما محمودا الذي وعدته';
const DUA_ENGLISH =
  'O Allah, Lord of this perfect call and of the prayer about to be established, grant Muhammad the intercession and the favor, and raise him to the praised station that You have promised him.';

const KIND_LABELS: Record<ActiveAlertPayload['kind'], string> = {
  prayer: 'Prayer time',
  pre_reminder: 'Early alert',
  iqamah: 'Iqamah'
};

export function FloatingAlertWindow() {
  const { settings } = useSettings();
  const { audio, receivedAt, stop } = useAudio();
  const elapsed = useAudioProgress(audio, receivedAt);
  const [alert, setAlert] = useState<ActiveAlertPayload | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [problem, setProblem] = useState('');
  const card = useRef<HTMLElement>(null);
  useTheme(settings?.theme);

  useLayoutEffect(() => {
    const element = card.current;
    if (!alert || !element || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => {
      const height = Math.ceil(element.getBoundingClientRect().height);
      if (height > 0) {
        nida.resizeAlertWindow(height).catch(() => undefined);
      }
    });
    observer.observe(element, { box: 'border-box' });
    return () => observer.disconnect();
  }, [alert]);

  const load = useCallback(() => {
    nida
      .getActiveAlert()
      .then((active) => {
        setAlert(active);
        setProblem('');
      })
      .catch((cause) => setProblem(errorMessage(cause, 'The alert could not be read. Open Nida to check it.')))
      .finally(() => setLoaded(true));
  }, []);

  useEffect(() => {
    load();
    const stopListening = onNidaEvent('alert-triggered', (active) => {
      setAlert(active);
      setLoaded(true);
      setProblem('');
    });
    window.addEventListener('focus', load);
    return () => {
      stopListening();
      window.removeEventListener('focus', load);
    };
  }, [load]);

  const close = (action: Promise<void>): void => {
    action
      .then(() => setAlert(null))
      .catch((cause) => setProblem(errorMessage(cause, 'The alert did not close. Try again.')));
  };

  if (!alert) {
    return (
      <main className="alert-card">
        <p role="status">{problem || (loaded ? 'No alert is waiting.' : 'Reading the alert')}</p>
        {loaded && (
          <div className="alert-actions">
            <button type="button" className="btn" onClick={() => close(nida.dismissAlert())}>
              Close alert window
            </button>
          </div>
        )}
      </main>
    );
  }

  const playing = alert.isPlayingAudio && audio.isPlaying;
  const voiceName = audio.voiceName ?? alert.voiceName;

  return (
    <main ref={card} className="alert-card" aria-label={`${KIND_LABELS[alert.kind]}: ${alert.prayerName}`}>
      <div className="alert-head">
        <h1 className="alert-name">
          {alert.prayerName}
          {(settings?.showArabicNames ?? true) && (
            <span className="arabic" lang="ar" dir="rtl">
              {alert.prayerArabic}
            </span>
          )}
        </h1>
        <span className="alert-time">
          {KIND_LABELS[alert.kind]} · {alert.timeLabel}
        </span>
      </div>

      <p className="alert-voice">{playing && voiceName ? voiceName : alert.message}</p>

      {playing && (
        <div className="alert-progress">
          <progress max={Math.max(1, audio.durationSeconds)} value={elapsed} aria-label="Adhan progress" />
          <span>
            {formatDuration(elapsed)} / {formatDuration(audio.durationSeconds)}
          </span>
        </div>
      )}

      {problem && <p className="field-error">{problem}</p>}

      <div className="alert-actions">
        {playing ? (
          <button
            type="button"
            className="btn btn-primary"
            onClick={() => {
              stop();
              close(nida.dismissAlert());
            }}
          >
            Stop adhan
          </button>
        ) : (
          <button type="button" className="btn btn-primary" onClick={() => close(nida.dismissAlert())}>
            Dismiss alert
          </button>
        )}
        <button type="button" className="btn" onClick={() => close(nida.snoozeAlert(SNOOZE_MINUTES))}>
          Snooze 5m
        </button>
      </div>

      {alert.kind === 'prayer' && (
        <details className="alert-dua">
          <summary>Dua after the adhan</summary>
          <p className="arabic" lang="ar" dir="rtl">
            {DUA_ARABIC}
          </p>
          <p>{DUA_ENGLISH}</p>
        </details>
      )}
    </main>
  );
}
