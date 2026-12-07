import { useState } from 'react';
import { METHOD_IDS, METHOD_LABELS } from '../lib/format';
import type { AppSettings, AudioPlaybackState, CalculationMethodId, VoiceCatalogItem } from '../types/nida';
import { LocationPicker } from './LocationPicker';
import { PlayStopButton } from './PlayStopButton';

interface OnboardingSheetProps {
  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;
  voices: VoiceCatalogItem[] | null;
  audio: AudioPlaybackState;
  onPreview: (voiceId: string) => void;
  onStop: () => void;
  onOpenAccount?: () => void;
}

export function OnboardingSheet({
  settings,
  updateSettings,
  voices,
  audio,
  onPreview,
  onStop,
  onOpenAccount
}: OnboardingSheetProps) {
  const [step, setStep] = useState<1 | 2>(1);
  const { location } = settings;
  const choices = (voices ?? []).filter(
    (voice) => voice.kind === 'regular' && (voice.bundled || voice.downloaded || voice.custom)
  );
  const previewing = audio.isPlaying && audio.voiceId === settings.regularVoiceId;

  const finish = (): void => {
    if (audio.isPlaying) {
      onStop();
    }
    updateSettings({ onboarded: true });
  };

  return (
    <section className="onboarding" aria-labelledby="onboarding-title">
      <div className="onboarding-top">
        <span>Step {step} of 2</span>
        <button type="button" className="btn btn-quiet" onClick={finish}>
          Skip setup
        </button>
      </div>

      {step === 1 ? (
        <div className="stack">
          <h1 id="onboarding-title" className="screen-title">
            Where do you pray?
          </h1>
          <p className="location-current">
            <strong>{[location.city, location.country].filter(Boolean).join(', ')}</strong>
            <span className="muted-text">{location.timezone}</span>
          </p>
          <LocationPicker inputId="onboarding-city-search" onPick={(picked) => updateSettings({ location: picked })} />
          <label className="field">
            <span className="field-label">Calculation method</span>
            <select
              id="onboarding-method"
              name="method"
              className="field-control"
              value={settings.method}
              onChange={(event) => updateSettings({ method: event.target.value as CalculationMethodId })}
            >
              {METHOD_IDS.map((method) => (
                <option key={method} value={method}>
                  {METHOD_LABELS[method]}
                </option>
              ))}
            </select>
          </label>
          <div className="onboarding-actions">
            <button type="button" className="btn btn-primary" onClick={() => setStep(2)}>
              Continue to voice
            </button>
            {onOpenAccount && (
              <button type="button" className="btn btn-quiet" onClick={onOpenAccount}>
                Already have an account? Sign in
              </button>
            )}
          </div>
        </div>
      ) : (
        <div className="stack">
          <h1 id="onboarding-title" className="screen-title">
            Pick your muezzin
          </h1>
          <div className="voice-pick">
            <label className="field">
              <span className="field-label">Regular adhan voice</span>
              <select
                id="onboarding-regular-voice"
                name="regularVoiceId"
                className="field-control"
                value={settings.regularVoiceId}
                disabled={choices.length === 0}
                onChange={(event) => {
                  if (audio.isPlaying) {
                    onStop();
                  }
                  updateSettings({ regularVoiceId: event.target.value });
                }}
              >
                {choices.map((voice) => (
                  <option key={voice.id} value={voice.id}>
                    {voice.name}
                  </option>
                ))}
              </select>
            </label>
            <PlayStopButton
              playing={previewing}
              disabled={choices.length === 0}
              label={previewing ? 'Stop preview' : 'Preview this voice'}
              onToggle={() => (previewing ? onStop() : onPreview(settings.regularVoiceId))}
            />
          </div>
          {voices !== null && choices.length === 0 && (
            <p className="notice">No voices are installed yet. You can add one later in Settings → Voices.</p>
          )}
          <div className="onboarding-actions">
            <button type="button" className="btn" onClick={() => setStep(1)}>
              Back to location
            </button>
            <button type="button" className="btn btn-primary" onClick={finish}>
              Finish setup
            </button>
          </div>
        </div>
      )}
    </section>
  );
}
