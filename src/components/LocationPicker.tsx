import { useEffect, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { errorMessage } from '../lib/format';
import { useOnline } from '../lib/hooks';
import { nida } from '../lib/tauri';
import type { CitySearchResult, LocationConfig } from '../types/nida';

interface LocationPickerProps {
  inputId: string;
  onPick: (location: LocationConfig) => void;
}

type SearchStatus = 'idle' | 'loading' | 'ready' | 'error';

const SEARCH_DELAY_MS = 250;
const MIN_QUERY_LENGTH = 2;

export function LocationPicker({ inputId, onPick }: LocationPickerProps) {
  const online = useOnline();
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<CitySearchResult[]>([]);
  const [status, setStatus] = useState<SearchStatus>('idle');
  const [problem, setProblem] = useState('');
  const [detecting, setDetecting] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  const generation = useRef(0);
  const term = query.trim();

  useEffect(
    () => () => {
      generation.current += 1;
    },
    []
  );

  useEffect(() => {
    if (term.length < MIN_QUERY_LENGTH) {
      setStatus('idle');
      setResults([]);
      return;
    }
    let cancelled = false;
    setStatus('loading');
    setResults([]);
    const timer = window.setTimeout(() => {
      nida
        .searchCities(term)
        .then((list) => {
          if (!cancelled) {
            setResults(list);
            setStatus('ready');
          }
        })
        .catch((cause) => {
          if (!cancelled) {
            setResults([]);
            setProblem(
              errorMessage(cause, 'City search did not respond. Check your connection, or enter coordinates by hand.')
            );
            setStatus('error');
          }
        });
    }, SEARCH_DELAY_MS);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [term]);

  const editQuery = (value: string): void => {
    generation.current += 1;
    setDetecting(false);
    setQuery(value);
  };

  const choose = (city: CitySearchResult): void => {
    onPick({
      city: city.name,
      country: city.country,
      latitude: city.latitude,
      longitude: city.longitude,
      timezone: city.timezone
    });
    editQuery('');
    inputRef.current?.focus();
  };

  const detect = (): void => {
    generation.current += 1;
    const request = generation.current;
    setDetecting(true);
    nida
      .detectLocation()
      .then((location) => {
        if (generation.current !== request) {
          return;
        }
        onPick(location);
        setQuery('');
        setStatus('idle');
      })
      .catch((cause) => {
        if (generation.current !== request) {
          return;
        }
        setProblem(
          errorMessage(cause, 'Your location could not be detected. Search for your city or enter coordinates.')
        );
        setStatus('error');
      })
      .finally(() => {
        if (generation.current === request) {
          setDetecting(false);
        }
      });
  };

  const resultButtons = (): HTMLButtonElement[] =>
    Array.from(listRef.current?.querySelectorAll<HTMLButtonElement>('button') ?? []);

  const handleInputKey = (event: KeyboardEvent<HTMLInputElement>): void => {
    if (event.key === 'ArrowDown' && results.length > 0) {
      event.preventDefault();
      resultButtons()[0]?.focus();
    }
    if (event.key === 'Escape') {
      editQuery('');
    }
  };

  const handleResultKey = (event: KeyboardEvent<HTMLButtonElement>, index: number): void => {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const buttons = resultButtons();
      const target = index + (event.key === 'ArrowDown' ? 1 : -1);
      if (target < 0) {
        inputRef.current?.focus();
      } else {
        buttons[Math.min(buttons.length - 1, target)]?.focus();
      }
    }
    if (event.key === 'Escape') {
      inputRef.current?.focus();
    }
  };

  const statusText =
    status === 'loading'
      ? 'Searching cities'
      : status === 'error'
        ? problem
        : status === 'ready' && results.length === 0
          ? `No city matches "${term}". Check the spelling, or enter coordinates by hand.`
          : !online
            ? 'You are offline. Coordinates entered by hand still work.'
            : '';

  return (
    <div>
      <div className="picker-row">
        <label className="field" htmlFor={inputId}>
          <span className="field-label">Search for a city</span>
          <input
            ref={inputRef}
            id={inputId}
            name={inputId}
            className="field-control"
            type="search"
            autoComplete="off"
            spellCheck={false}
            value={query}
            onChange={(event) => editQuery(event.target.value)}
            onKeyDown={handleInputKey}
          />
        </label>
        <button type="button" className="btn" disabled={detecting} onClick={detect}>
          {detecting ? 'Detecting location' : 'Auto-detect location'}
        </button>
      </div>
      {results.length > 0 && (
        <ul ref={listRef} className="city-results" aria-label="Matching cities">
          {results.map((city, index) => (
            <li key={city.id}>
              <button
                type="button"
                className="city-result"
                onClick={() => choose(city)}
                onKeyDown={(event) => handleResultKey(event, index)}
              >
                <span>{city.name}</span>
                <span>{[city.admin1, city.country].filter(Boolean).join(', ')}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      <p className="picker-status" role="status">
        {statusText}
      </p>
    </div>
  );
}
