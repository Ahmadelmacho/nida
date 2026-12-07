import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { LocationPicker } from '../components/LocationPicker';
import {
  HIGH_LATITUDE_LABELS,
  MADHAB_LABELS,
  METHOD_IDS,
  METHOD_LABELS,
  formatCoordinates
} from '../lib/format';
import type {
  AppSettings,
  CalculationMethodId,
  DaySchedule,
  HighLatitudeRuleId,
  LocationConfig,
  MadhabId
} from '../types/nida';

interface LocationViewProps {
  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;
  schedule: DaySchedule | null;
  embedded?: boolean;
}

interface CoordinateDraft {
  latitude: string;
  longitude: string;
  timezone: string;
}

type CoordinateErrors = Partial<Record<keyof CoordinateDraft, string>>;

const MADHAB_IDS = Object.keys(MADHAB_LABELS) as MadhabId[];
const HIGH_LATITUDE_IDS = Object.keys(HIGH_LATITUDE_LABELS) as HighLatitudeRuleId[];

const draftOf = (location: LocationConfig): CoordinateDraft => ({
  latitude: String(location.latitude),
  longitude: String(location.longitude),
  timezone: location.timezone
});

function isTimezone(zone: string): boolean {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: zone });
    return zone.trim().length > 0;
  } catch {
    return false;
  }
}

function validate(draft: CoordinateDraft): CoordinateErrors {
  const errors: CoordinateErrors = {};
  const latitude = Number(draft.latitude);
  const longitude = Number(draft.longitude);
  if (draft.latitude.trim() === '' || !Number.isFinite(latitude) || Math.abs(latitude) > 90) {
    errors.latitude = 'Enter a latitude from -90 to 90.';
  }
  if (draft.longitude.trim() === '' || !Number.isFinite(longitude) || Math.abs(longitude) > 180) {
    errors.longitude = 'Enter a longitude from -180 to 180.';
  }
  if (!isTimezone(draft.timezone.trim())) {
    errors.timezone = 'Enter a timezone name such as Asia/Dubai.';
  }
  return errors;
}

export function LocationView({ settings, updateSettings, schedule, embedded = false }: LocationViewProps) {
  const { location } = settings;
  const [draft, setDraft] = useState<CoordinateDraft>(() => draftOf(location));
  const [errors, setErrors] = useState<CoordinateErrors>({});

  useEffect(() => {
    setDraft(draftOf({ ...location }));
    setErrors({});
  }, [location.latitude, location.longitude, location.timezone]);

  const submitCoordinates = (event: FormEvent<HTMLFormElement>): void => {
    event.preventDefault();
    const found = validate(draft);
    setErrors(found);
    if (Object.keys(found).length > 0) {
      return;
    }
    const latitude = Number(draft.latitude);
    const longitude = Number(draft.longitude);
    const moved = latitude !== location.latitude || longitude !== location.longitude;
    updateSettings({
      location: {
        city: moved ? 'Custom location' : location.city,
        country: moved ? '' : location.country,
        latitude,
        longitude,
        timezone: draft.timezone.trim()
      }
    });
  };

  const coordinateField = (key: keyof CoordinateDraft, label: string, wide = false) => (
    <div className={wide ? 'field field-wide' : 'field'}>
      <label className="field-label" htmlFor={`coordinate-${key}`}>
        {label}
      </label>
      <input
        id={`coordinate-${key}`}
        name={key}
        className="field-control numeric"
        type="text"
        inputMode={key === 'timezone' ? 'text' : 'decimal'}
        spellCheck={false}
        value={draft[key]}
        aria-invalid={Boolean(errors[key])}
        aria-describedby={errors[key] ? `coordinate-${key}-error` : undefined}
        onChange={(event) => setDraft({ ...draft, [key]: event.target.value })}
      />
      {errors[key] && (
        <span id={`coordinate-${key}-error`} className="field-error">
          {errors[key]}
        </span>
      )}
    </div>
  );

  return (
    <div className={embedded ? 'settings-subscreen' : 'screen'}>
      {!embedded && <h1 className="screen-title">Location</h1>}
      <p className="screen-lede">Prayer times are calculated on this PC from your coordinates and method.</p>

      <div className="location-grid">
        <div className="stack">
          <p className="location-current">
            <strong>{[location.city, location.country].filter(Boolean).join(', ')}</strong>
            <span className="muted-text numeric">
              {formatCoordinates(location.latitude, location.longitude)} · {location.timezone}
            </span>
          </p>

          <LocationPicker inputId="location-city-search" onPick={(picked) => updateSettings({ location: picked })} />

          <h2 className="section-title">Coordinates</h2>
          <form className="coordinate-form" noValidate onSubmit={submitCoordinates}>
            {coordinateField('latitude', 'Latitude')}
            {coordinateField('longitude', 'Longitude')}
            {coordinateField('timezone', 'Timezone', true)}
            <button type="submit" className="btn">
              Save coordinates
            </button>
          </form>
        </div>

        <div className="stack">
          <label className="field">
            <span className="field-label">Calculation method</span>
            <select
              id="location-method"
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
          <label className="field">
            <span className="field-label">Madhab, for Asr</span>
            <select
              id="location-madhab"
              name="madhab"
              className="field-control"
              value={settings.madhab}
              onChange={(event) => updateSettings({ madhab: event.target.value as MadhabId })}
            >
              {MADHAB_IDS.map((madhab) => (
                <option key={madhab} value={madhab}>
                  {MADHAB_LABELS[madhab]}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span className="field-label">High-latitude rule</span>
            <select
              id="location-high-latitude-rule"
              name="highLatitudeRule"
              className="field-control"
              value={settings.highLatitudeRule}
              onChange={(event) => updateSettings({ highLatitudeRule: event.target.value as HighLatitudeRuleId })}
            >
              {HIGH_LATITUDE_IDS.map((rule) => (
                <option key={rule} value={rule}>
                  {HIGH_LATITUDE_LABELS[rule]}
                </option>
              ))}
            </select>
          </label>

          <section aria-label="Today's recalculated times">
            <h2 className="section-title">Today with these settings</h2>
            {schedule ? (
              <dl className="preview-times">
                {schedule.prayers.map((prayer) => (
                  <div key={prayer.id} className="preview-pair">
                    <dt>{prayer.name}</dt>
                    <dd>{prayer.formattedTime}</dd>
                  </div>
                ))}
              </dl>
            ) : (
              <p className="muted-text" role="status">
                Calculating today's times
              </p>
            )}
          </section>
        </div>
      </div>
    </div>
  );
}
