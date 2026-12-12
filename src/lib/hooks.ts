import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  ActiveSnooze,
  AppSettings,
  AudioPlaybackState,
  DaySchedule,
  EmailStartResponse,
  PrayerId,
  PrayerMark,
  SyncStatePayload,
  ThemeMode,
  VoiceCatalogItem
} from '../types/nida';
import { errorMessage } from './format';
import { nida, onNidaEvent, onSnoozesUpdated, onSyncState, onTrackerUpdated } from './tauri';

export type ResolvedMode = 'dark' | 'light';

const SAVE_DELAY_MS = 200;
const SCHEDULE_RESYNC_MS = 60000;
const DUE_RETRY_MS = 1500;
const DARK_QUERY = '(prefers-color-scheme: dark)';
export const TRACKED_PRAYERS: PrayerId[] = ['fajr', 'dhuhr', 'asr', 'maghrib', 'isha'];

export const IDLE_AUDIO: AudioPlaybackState = {
  isPlaying: false,
  voiceId: null,
  voiceName: null,
  prayerId: null,
  prayerName: null,
  prayerArabic: null,
  elapsedSeconds: 0,
  durationSeconds: 0,
  isTest: false
};

export function useNow(intervalMs: number): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(timer);
  }, [intervalMs]);
  return now;
}

export function useOnline(): boolean {
  const [online, setOnline] = useState(() => navigator.onLine !== false);
  useEffect(() => {
    const sync = (): void => setOnline(navigator.onLine !== false);
    window.addEventListener('online', sync);
    window.addEventListener('offline', sync);
    return () => {
      window.removeEventListener('online', sync);
      window.removeEventListener('offline', sync);
    };
  }, []);
  return online;
}

function systemMode(): ResolvedMode {
  const prefersLight = typeof window.matchMedia === 'function' && !window.matchMedia(DARK_QUERY).matches;
  return prefersLight ? 'light' : 'dark';
}

export function useTheme(theme: ThemeMode | undefined): ResolvedMode {
  const [system, setSystem] = useState<ResolvedMode>(systemMode);

  useEffect(() => {
    if (theme !== 'system' || typeof window.matchMedia !== 'function') {
      return;
    }
    const media = window.matchMedia(DARK_QUERY);
    const sync = (): void => setSystem(media.matches ? 'dark' : 'light');
    sync();
    media.addEventListener('change', sync);
    return () => media.removeEventListener('change', sync);
  }, [theme]);

  const mode: ResolvedMode = theme === 'light' ? 'light' : theme === 'system' ? system : 'dark';

  useEffect(() => {
    document.documentElement.dataset.mode = mode;
  }, [mode]);

  return mode;
}

export function useSettings(onSaved?: () => void) {
  const [settings, setSettings] = useState<AppSettings | null>(null);
  const [error, setError] = useState<string | null>(null);
  const latest = useRef<AppSettings | null>(null);
  const timer = useRef<number | null>(null);
  const savesInFlight = useRef(0);
  const savedCallback = useRef(onSaved);
  savedCallback.current = onSaved;

  const accept = useCallback((next: AppSettings) => {
    latest.current = next;
    setSettings(next);
  }, []);

  const acceptRemote = useCallback(
    (next: AppSettings) => {
      const local = latest.current;
      const saving = timer.current !== null || savesInFlight.current > 0;
      accept(saving && local ? { ...local, customVoices: next.customVoices } : next);
    },
    [accept]
  );

  const reload = useCallback(() => {
    setError(null);
    nida
      .getSettings()
      .then(acceptRemote)
      .catch((cause) =>
        setError(errorMessage(cause, 'Nida could not read your settings. Restart the app and try again.'))
      );
  }, [acceptRemote]);

  const sync = useCallback(() => {
    nida
      .getSettings()
      .then(acceptRemote)
      .catch(() => undefined);
  }, [acceptRemote]);

  const flush = useCallback(() => {
    timer.current = null;
    const pending = latest.current;
    if (!pending) {
      return;
    }
    savesInFlight.current += 1;
    nida
      .saveSettings(pending)
      .then((saved) => {
        if (timer.current === null && savesInFlight.current === 1) {
          accept({ ...saved, customVoices: (latest.current ?? saved).customVoices });
        }
        setError(null);
        savedCallback.current?.();
      })
      .catch((cause) => setError(errorMessage(cause, 'Your change was not saved. Change it again to retry.')))
      .finally(() => {
        savesInFlight.current -= 1;
      });
  }, [accept]);

  const update = useCallback(
    (patch: Partial<AppSettings>) => {
      if (!latest.current) {
        return;
      }
      accept({ ...latest.current, ...patch });
      if (timer.current !== null) {
        window.clearTimeout(timer.current);
      }
      timer.current = window.setTimeout(flush, SAVE_DELAY_MS);
    },
    [accept, flush]
  );

  useEffect(() => {
    reload();
    const stop = onNidaEvent('settings-updated', acceptRemote);
    return () => {
      stop();
      if (timer.current !== null) {
        window.clearTimeout(timer.current);
        flush();
      }
    };
  }, [reload, acceptRemote, flush]);

  return { settings, error, update, reload, sync };
}

export function useSchedule() {
  const [snapshot, setSnapshot] = useState<{ schedule: DaySchedule; receivedAt: number } | null>(null);
  const [error, setError] = useState<string | null>(null);

  const accept = useCallback((schedule: DaySchedule) => {
    setSnapshot({ schedule, receivedAt: Date.now() });
    setError(null);
  }, []);

  const refresh = useCallback((): Promise<boolean> => {
    return nida
      .getTodaySchedule()
      .then((next) => {
        accept(next);
        return true;
      })
      .catch((cause) => {
        setError(errorMessage(cause, 'Prayer times could not be calculated. Check your location and try again.'));
        return false;
      });
  }, [accept]);

  const toggleMute = useCallback(
    (prayerId: PrayerId) => {
      nida
        .toggleMutePrayer(prayerId)
        .then(accept)
        .catch((cause) => setError(errorMessage(cause, 'The mute setting was not saved. Try again.')));
    },
    [accept]
  );

  useEffect(() => {
    refresh();
    const stop = onNidaEvent('schedule-updated', accept);
    const timer = window.setInterval(refresh, SCHEDULE_RESYNC_MS);
    return () => {
      stop();
      window.clearInterval(timer);
    };
  }, [refresh, accept]);

  useEffect(() => {
    const nextTime = snapshot?.schedule.nextPrayer?.timestampMs;
    if (!nextTime) return;
    const delay = nextTime - Date.now();
    const timer = window.setTimeout(refresh, delay > 0 ? delay : DUE_RETRY_MS);
    return () => window.clearTimeout(timer);
  }, [snapshot, refresh]);

  return {
    schedule: snapshot?.schedule ?? null,
    receivedAt: snapshot?.receivedAt ?? 0,
    error,
    refresh,
    toggleMute
  };
}

export function useLiveSchedule(schedule: DaySchedule | null, receivedAt: number) {
  const now = useNow(1000);
  const elapsedSeconds = schedule ? Math.max(0, Math.floor((now - receivedAt) / 1000)) : 0;
  const secondsToNext = schedule ? Math.max(0, schedule.secondsToNext - elapsedSeconds) : 0;
  const nowMinutes = schedule ? (schedule.nowMinutes + elapsedSeconds / 60) % 1440 : 0;
  return { secondsToNext, nowMinutes };
}

export function useAudio() {
  const [snapshot, setSnapshot] = useState({ state: IDLE_AUDIO, receivedAt: 0 });
  const [error, setError] = useState<string | null>(null);

  const accept = useCallback((state: AudioPlaybackState) => {
    setSnapshot({ state, receivedAt: Date.now() });
  }, []);

  const run = useCallback(
    (action: Promise<AudioPlaybackState>) => {
      action
        .then((state) => {
          accept(state);
          setError(null);
        })
        .catch((cause) =>
          setError(errorMessage(cause, 'The sound could not be played. Check that the audio file still exists.'))
        );
    },
    [accept]
  );

  const preview = useCallback((voiceId: string) => run(nida.playVoicePreview(voiceId)), [run]);
  const testAdhan = useCallback((prayerId: PrayerId) => run(nida.testAdhan(prayerId)), [run]);
  const stop = useCallback(() => run(nida.stopAudio()), [run]);

  useEffect(() => {
    nida
      .getAudioState()
      .then(accept)
      .catch(() => undefined);
    return onNidaEvent('audio-state', accept);
  }, [accept]);

  return { audio: snapshot.state, receivedAt: snapshot.receivedAt, error, preview, testAdhan, stop };
}

export function useAudioProgress(audio: AudioPlaybackState, receivedAt: number): number {
  const now = useNow(500);
  if (!audio.isPlaying) {
    return audio.elapsedSeconds;
  }
  const elapsed = audio.elapsedSeconds + Math.max(0, now - receivedAt) / 1000;
  return audio.durationSeconds > 0 ? Math.min(audio.durationSeconds, elapsed) : elapsed;
}

export function useVoices(onCustomVoicesChanged?: () => void) {
  const [voices, setVoices] = useState<VoiceCatalogItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [progress, setProgress] = useState<Record<string, number>>({});
  const changedCallback = useRef(onCustomVoicesChanged);
  changedCallback.current = onCustomVoicesChanged;

  const load = useCallback(() => {
    nida
      .listVoices()
      .then((list) => {
        setVoices(list);
        setError(null);
      })
      .catch((cause) => setError(errorMessage(cause, 'The voice list could not be read. Try again.')));
  }, []);

  const download = useCallback((voiceId: string) => {
    setProgress((current) => ({ ...current, [voiceId]: 0 }));
    nida
      .downloadVoice(voiceId)
      .then((item) => {
        setVoices((current) => (current ?? []).map((voice) => (voice.id === item.id ? item : voice)));
        setError(null);
      })
      .catch((cause) =>
        setError(errorMessage(cause, 'The download did not finish. Check your connection and try again.'))
      )
      .finally(() =>
        setProgress((current) => {
          const next = { ...current };
          delete next[voiceId];
          return next;
        })
      );
  }, []);

  const remove = useCallback((voiceId: string) => {
    nida
      .deleteVoice(voiceId)
      .then((list) => {
        setVoices(list);
        setError(null);
        changedCallback.current?.();
      })
      .catch((cause) => setError(errorMessage(cause, 'The voice could not be deleted. Try again.')));
  }, []);

  const importCustom = useCallback(
    (name: string, kind: VoiceCatalogItem['kind'], sourcePath: string): Promise<boolean> =>
      nida
        .importCustomVoice(name, kind, sourcePath)
        .then((item) => {
          setVoices((current) => [...(current ?? []).filter((voice) => voice.id !== item.id), item]);
          setError(null);
          changedCallback.current?.();
          return true;
        })
        .catch((cause) => {
          setError(
            errorMessage(cause, 'The file could not be imported. Pick an MP3, WAV, OGG or FLAC file and try again.')
          );
          return false;
        }),
    []
  );

  useEffect(() => {
    load();
    return onNidaEvent('voice-download-progress', ({ voiceId, progress: value }) => {
      setProgress((current) => ({ ...current, [voiceId]: Math.min(100, Math.max(0, value)) / 100 }));
    });
  }, [load]);

  return { voices, error, progress, load, download, remove, importCustom };
}

export type VoicesState = ReturnType<typeof useVoices>;

export function useSnoozes() {
  const [snoozes, setSnoozes] = useState<ActiveSnooze[]>([]);

  useEffect(() => {
    let updated = false;
    nida
      .listSnoozes()
      .then((items) => {
        if (!updated) {
          setSnoozes(items);
        }
      })
      .catch(() => undefined);
    return onSnoozesUpdated((items) => {
      updated = true;
      setSnoozes(items);
    });
  }, []);

  const cancelSnooze = useCallback(
    (id: string): Promise<void> =>
      nida
        .cancelSnooze(id)
        .then(setSnoozes)
        .catch(() => undefined),
    []
  );

  return { snoozes, cancelSnooze };
}

const trackerKey = (dateIso: string, prayerId: PrayerId): string => `${dateIso}|${prayerId}`;

function isExpired(schedule: DaySchedule | null, dateIso: string, prayerId: PrayerId): boolean {
  if (!schedule || prayerId === 'sunrise' || dateIso > schedule.dateIso) {
    return false;
  }
  if (dateIso === schedule.dateIso) {
    const next = TRACKED_PRAYERS[TRACKED_PRAYERS.indexOf(prayerId) + 1];
    return schedule.prayers.some((prayer) => prayer.id === next && prayer.isPast);
  }
  if (prayerId !== 'isha' && prayerId !== 'maghrib') return true;
  const yesterday = new Date(Date.parse(schedule.dateIso) - 86400000).toISOString().slice(0, 10);
  if (dateIso !== yesterday) return true;
  if (prayerId === 'isha') {
    return schedule.prayers.some((prayer) => prayer.id === 'fajr' && prayer.isPast);
  }
  return schedule.nextPrayer?.id !== 'isha' || schedule.prayers.some((prayer) => prayer.isNext);
}

function nextPrayerMark(mark: PrayerMark | undefined, expired: boolean): PrayerMark | null {
  if (mark === 'on_time') return 'late';
  if (mark === 'late') return expired ? 'missed' : null;
  return 'on_time';
}

export function useTracker(from: string, to: string, schedule: DaySchedule | null) {
  const range = `${from}|${to}`;
  const [snapshot, setSnapshot] = useState<{ range: string; marks: Map<string, PrayerMark> } | null>(null);
  const [failed, setFailed] = useState(false);
  const [reloadFailed, setReloadFailed] = useState(false);
  const [loadFailure, setLoadFailure] = useState<{ range: string; message: string } | null>(null);
  const rangeNow = useRef(range);
  const latest = useRef<Map<string, PrayerMark> | null>(null);
  const confirmed = useRef(new Map<string, PrayerMark | undefined>());
  const writes = useRef(0);
  const queue = useRef<Promise<void>>(Promise.resolve());
  const reload = useRef<() => void>(() => undefined);
  const marks = snapshot?.range === range ? snapshot.marks : null;
  const loadError = marks === null && loadFailure?.range === range ? loadFailure.message : null;
  rangeNow.current = range;
  latest.current = marks;

  const put = useCallback(
    (key: string, mark: PrayerMark | undefined): boolean => {
      if (rangeNow.current !== range) {
        return false;
      }
      const next = new Map(latest.current);
      if (mark) {
        next.set(key, mark);
      } else {
        next.delete(key);
      }
      latest.current = next;
      setSnapshot({ range, marks: next });
      return true;
    },
    [range]
  );

  useEffect(() => {
    let live = true;
    const accept = (next: Map<string, PrayerMark>): void => {
      confirmed.current.clear();
      latest.current = next;
      setReloadFailed(false);
      setLoadFailure(null);
      setSnapshot({ range, marks: next });
    };
    const load = (): void => {
      nida
        .getTrackerRange(from, to)
        .then((result) => {
          if (live && writes.current === 0) {
            accept(new Map(result.entries.map((entry) => [trackerKey(entry.dateIso, entry.prayerId), entry.status])));
          }
        })
        .catch((cause) => {
          if (!live || writes.current > 0) {
            return;
          }
          if (latest.current) {
            setReloadFailed(true);
          } else {
            setLoadFailure({
              range,
              message: errorMessage(cause, 'The prayer tracker could not be read. Try again.')
            });
          }
        });
    };
    reload.current = load;
    load();
    const stop = onTrackerUpdated(({ dateIso, prayerId, status }) => {
      if (writes.current > 0 || dateIso < from || dateIso > to) {
        return;
      }
      if (!latest.current) {
        load();
        return;
      }
      confirmed.current.clear();
      put(trackerKey(dateIso, prayerId), status ?? undefined);
    });
    return () => {
      live = false;
      stop();
    };
  }, [from, to, range, put]);

  const setMark = useCallback(
    (dateIso: string, prayerId: PrayerId, status: PrayerMark | null): Promise<void> => {
      const key = trackerKey(dateIso, prayerId);
      const previous = latest.current?.get(key);
      const mark = status ?? undefined;
      if (!latest.current || !put(key, mark)) {
        return Promise.resolve();
      }
      if (!confirmed.current.has(key)) {
        confirmed.current.set(key, previous);
      }
      setFailed(false);
      writes.current += 1;
      const save = queue.current
        .then(() => nida.setPrayerMark(dateIso, prayerId, status))
        .then(
          () => {
            confirmed.current.set(key, mark);
          },
          () => {
            put(key, confirmed.current.get(key));
            setFailed(true);
          }
        )
        .finally(() => {
          writes.current -= 1;
          if (writes.current === 0) {
            reload.current();
          }
        });
      queue.current = save;
      return save;
    },
    [put]
  );

  const cycleMark = useCallback(
    (dateIso: string, prayerId: PrayerId): Promise<void> => {
      const current = latest.current?.get(trackerKey(dateIso, prayerId));
      return setMark(dateIso, prayerId, nextPrayerMark(current, isExpired(schedule, dateIso, prayerId)));
    },
    [setMark, schedule]
  );

  const retryLoad = useCallback(() => {
    setLoadFailure(null);
    setReloadFailed(false);
    reload.current();
  }, []);

  return {
    markFor(dateIso: string, prayerId: PrayerId): PrayerMark | undefined {
      if (!marks) return undefined;
      const saved = marks.get(trackerKey(dateIso, prayerId));
      return saved ?? (isExpired(schedule, dateIso, prayerId) ? 'missed' : undefined);
    },
    loading: marks === null && loadError === null,
    loadError,
    reloadFailed,
    retryLoad,
    cycleMark,
    setMark,
    failed
  };
}

const EMPTY_SYNC_STATE: SyncStatePayload = {
  signedIn: false,
  user: null,
  rememberedAccount: null,
  status: 'signed_out',
  lastSyncedAtMs: null,
  pendingCount: 0,
  googleAuthPending: false,
  error: null,
  serverUrl: ''
};

export function useSync() {
  const [syncState, setSyncState] = useState<SyncStatePayload>(EMPTY_SYNC_STATE);

  useEffect(() => {
    let active = true;
    nida
      .getSyncState()
      .then((next) => {
        if (active) {
          setSyncState(next);
        }
      })
      .catch(() => undefined);
    const stop = onSyncState((next) => {
      if (active) {
        setSyncState(next);
      }
    });
    return () => {
      active = false;
      stop();
    };
  }, []);

  const startEmailSignIn = useCallback((email: string): Promise<EmailStartResponse> => nida.startEmailSignIn(email), []);

  const verifyEmailSignIn = useCallback(async (email: string, code: string): Promise<SyncStatePayload> => {
    const next = await nida.verifyEmailSignIn(email, code);
    setSyncState(next);
    return next;
  }, []);

  const startGoogleSignIn = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.startGoogleSignIn();
    setSyncState(next);
    return next;
  }, []);

  const cancelGoogleSignIn = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.cancelGoogleSignIn();
    setSyncState(next);
    return next;
  }, []);

  const syncNow = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.syncNow();
    setSyncState(next);
    return next;
  }, []);

  const signOut = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.signOut();
    setSyncState(next);
    return next;
  }, []);

  const forgetRemembered = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.forgetRememberedAccount();
    setSyncState(next);
    return next;
  }, []);

  const deleteAccount = useCallback(async (): Promise<SyncStatePayload> => {
    const next = await nida.deleteSyncAccount();
    setSyncState(next);
    return next;
  }, []);

  return {
    syncState,
    startEmailSignIn,
    verifyEmailSignIn,
    startGoogleSignIn,
    cancelGoogleSignIn,
    syncNow,
    signOut,
    forgetRemembered,
    deleteAccount
  };
}

export type SyncController = ReturnType<typeof useSync>;
