import { useState } from 'react';
import type { FormEvent } from 'react';
import { PlayStopButton } from '../components/PlayStopButton';
import { VOICE_KIND_LABELS, formatFileSize } from '../lib/format';
import { useOnline } from '../lib/hooks';
import type { VoicesState } from '../lib/hooks';
import { isTauri, pickAudioFile } from '../lib/tauri';
import type { AppSettings, AudioPlaybackState, VoiceCatalogItem } from '../types/nida';

interface VoicesViewProps {
  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;
  voicesState: VoicesState;
  audio: AudioPlaybackState;
  onPreview: (voiceId: string) => void;
  onStop: () => void;
  embedded?: boolean;
}

type VoiceKind = VoiceCatalogItem['kind'];
type FilterId = 'all' | 'regular' | 'fajr' | 'custom';
type AssignmentKey = 'regularVoiceId' | 'fajrVoiceId' | 'duaVoiceId';

const FILTERS: { id: FilterId; label: string }[] = [
  { id: 'all', label: 'All' },
  { id: 'regular', label: 'Regular' },
  { id: 'fajr', label: 'Fajr' },
  { id: 'custom', label: 'Custom' }
];

const ASSIGNMENTS: { key: AssignmentKey; kind: VoiceKind }[] = [
  { key: 'regularVoiceId', kind: 'regular' },
  { key: 'fajrVoiceId', kind: 'fajr' },
  { key: 'duaVoiceId', kind: 'dua' }
];

const FADE_SECONDS = 3;

const isInstalled = (voice: VoiceCatalogItem): boolean => voice.downloaded || voice.localPath !== null;

function fileStem(path: string): string {
  const fileName = path.split('\\').join('/').split('/').pop() ?? '';
  const dot = fileName.lastIndexOf('.');
  return dot > 0 ? fileName.slice(0, dot) : fileName;
}

export function VoicesView({
  settings,
  updateSettings,
  voicesState,
  audio,
  onPreview,
  onStop,
  embedded = false
}: VoicesViewProps) {
  const { voices, progress, load, download, remove, importCustom } = voicesState;
  const online = useOnline();
  const [filter, setFilter] = useState<FilterId>('all');
  const [draft, setDraft] = useState<{ path: string; name: string; kind: VoiceKind } | null>(null);
  const [importNote, setImportNote] = useState('');

  if (!voices) {
    return (
      <div className={embedded ? 'settings-subscreen' : 'screen'}>
        <div className="state-panel" role="status">
          <strong>{voicesState.error ? 'The voice list did not load' : 'Reading the voice list'}</strong>
          {voicesState.error && (
            <button type="button" className="btn" onClick={load}>
              Reload voices
            </button>
          )}
        </div>
      </div>
    );
  }

  const assignedTo = (voiceId: string): string | null => {
    const match = ASSIGNMENTS.find(({ key }) => settings[key] === voiceId);
    return match ? VOICE_KIND_LABELS[match.kind] : null;
  };

  const visible = voices.filter((voice) =>
    filter === 'all' ? true : filter === 'custom' ? voice.custom : voice.kind === filter && !voice.custom
  );

  const startImport = (): void => {
    setImportNote('');
    if (!isTauri()) {
      setImportNote('Importing a file works in the installed Nida app.');
      return;
    }
    pickAudioFile()
      .then((path) => {
        if (path) {
          setDraft({ path, name: fileStem(path), kind: 'regular' });
        }
      })
      .catch(() => setImportNote('The file picker did not open. Try again.'));
  };

  const submitImport = (event: FormEvent<HTMLFormElement>): void => {
    event.preventDefault();
    if (!draft || draft.name.trim().length === 0) {
      return;
    }
    importCustom(draft.name.trim(), draft.kind, draft.path).then((saved) => {
      if (saved) {
        setDraft(null);
        setFilter('custom');
      }
    });
  };

  return (
    <div className={embedded ? 'settings-subscreen' : 'screen'}>
      {!embedded && <h1 className="screen-title">Voices</h1>}
      <p className="screen-lede">Pick the muezzin for each call, and preview any voice before you use it.</p>

      <div className="assignment-row">
        {ASSIGNMENTS.map(({ key, kind }) => (
          <label key={key} className="field">
            <span className="field-label">{VOICE_KIND_LABELS[kind]}</span>
            <select
              id={`voice-assignment-${kind}`}
              name={key}
              className="field-control"
              value={settings[key]}
              onChange={(event) => updateSettings({ [key]: event.target.value })}
            >
              {voices
                .filter((voice) => voice.kind === kind && (isInstalled(voice) || voice.id === settings[key]))
                .map((voice) => (
                  <option key={voice.id} value={voice.id}>
                    {voice.name}
                  </option>
                ))}
            </select>
          </label>
        ))}
      </div>

      <div className="filter-tabs" role="group" aria-label="Filter voices">
        {FILTERS.map(({ id, label }) => (
          <button
            key={id}
            type="button"
            className="filter-tab"
            aria-pressed={filter === id}
            onClick={() => setFilter(id)}
          >
            {label}
          </button>
        ))}
      </div>

      {!online && <p className="notice">You are offline. Bundled and downloaded voices still play.</p>}

      {visible.length === 0 ? (
        <p className="state-panel">
          {filter === 'custom'
            ? 'You have no custom voices yet. Import an MP3, WAV, OGG or FLAC file to add one.'
            : 'No voices match this filter.'}
        </p>
      ) : (
        <ul className="voice-list" aria-label="Voice list">
          {visible.map((voice) => {
            const playing = audio.isPlaying && audio.voiceId === voice.id;
            const installed = isInstalled(voice);
            const role = assignedTo(voice.id);
            const downloadProgress = progress[voice.id];
            const downloading = downloadProgress !== undefined;
            const downloadable = !installed && !voice.bundled && !voice.custom;
            const playLabel = playing
              ? `Stop ${voice.name}`
              : installed
                ? `Play ${voice.name}`
                : downloadable
                  ? `Download ${voice.name} to play it`
                  : `The file for ${voice.name} is missing`;
            return (
              <li key={voice.id} className="voice-row">
                <PlayStopButton
                  playing={playing}
                  disabled={!installed}
                  label={playLabel}
                  onToggle={() => (playing ? onStop() : onPreview(voice.id))}
                />
                <div>
                  <p className="voice-name">{voice.name}</p>
                  <p className="voice-origin numeric">
                    {voice.origin}
                    {voice.sizeKb > 0 ? ` · ${formatFileSize(voice.sizeKb)}` : ''}
                  </p>
                </div>
                <div className="voice-status">
                  {role && <span className="voice-in-use">In use: {role}</span>}
                  {downloading && (
                    <>
                      <progress max={1} value={downloadProgress} aria-label={`Downloading ${voice.name}`} />
                      <span className="numeric">{Math.round(downloadProgress * 100)}%</span>
                    </>
                  )}
                  {!downloading && installed && (
                    <span>{voice.bundled ? 'Bundled' : voice.custom ? 'Custom' : 'Downloaded'}</span>
                  )}
                  {!downloading && !installed && !downloadable && <span>File missing</span>}
                  {!downloading && downloadable && (
                    <button
                      type="button"
                      className="btn"
                      disabled={!online}
                      aria-label={`Download ${voice.name}`}
                      onClick={() => download(voice.id)}
                    >
                      Download
                    </button>
                  )}
                  {!downloading && !voice.bundled && (installed || voice.custom) && !role && (
                    <button
                      type="button"
                      className="btn btn-quiet btn-danger"
                      aria-label={`Delete ${voice.name}`}
                      onClick={() => remove(voice.id)}
                    >
                      Delete
                    </button>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <div className="voices-footer">
        <label className="volume-control">
          <span>Volume</span>
          <input
            id="voices-volume"
            name="volume"
            type="range"
            min={0}
            max={100}
            step={1}
            value={settings.volume}
            onChange={(event) => updateSettings({ volume: Number(event.target.value) })}
          />
          <output>{settings.volume}%</output>
        </label>
        <label className="check-row">
          <input
            id="voices-fade-in"
            name="fadeIn"
            type="checkbox"
            checked={settings.fadeInSeconds > 0}
            onChange={(event) => updateSettings({ fadeInSeconds: event.target.checked ? FADE_SECONDS : 0 })}
          />
          <span>3s fade-in</span>
        </label>
        <button type="button" className="btn voices-footer-end" onClick={startImport}>
          Import audio file...
        </button>
      </div>

      {importNote && (
        <p className="picker-status" role="status">
          {importNote}
        </p>
      )}

      {draft && (
        <form className="import-form" onSubmit={submitImport}>
          <label className="field">
            <span className="field-label">Voice name</span>
            <input
              id="custom-voice-name"
              name="customVoiceName"
              className="field-control"
              type="text"
              required
              value={draft.name}
              onChange={(event) => setDraft({ ...draft, name: event.target.value })}
            />
          </label>
          <label className="field">
            <span className="field-label">Use it as</span>
            <select
              id="custom-voice-kind"
              name="customVoiceKind"
              className="field-control"
              value={draft.kind}
              onChange={(event) => setDraft({ ...draft, kind: event.target.value as VoiceKind })}
            >
              {ASSIGNMENTS.map(({ kind }) => (
                <option key={kind} value={kind}>
                  {VOICE_KIND_LABELS[kind]}
                </option>
              ))}
            </select>
          </label>
          <button type="submit" className="btn btn-primary">
            Add voice
          </button>
          <button type="button" className="btn btn-quiet" onClick={() => setDraft(null)}>
            Cancel import
          </button>
        </form>
      )}
    </div>
  );
}
