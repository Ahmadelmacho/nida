import { useCallback, useEffect, useRef, useState } from 'react';
import { TABS } from './tabs';
import type { TabId } from './tabs';
import { isTauri, nida } from './tauri';

const ZOOM_MIN = 0.75;
const ZOOM_MAX = 1.5;
const ZOOM_STEP = 0.1;
const ZOOM_DEFAULT = 1;
const STEP_TOLERANCE = 0.000001;
const WHEEL_UNITS_PER_STEP = 100;
const LAST_TAB_DIGIT = 9;

const clampZoom = (factor: number): number => Math.round(Math.min(ZOOM_MAX, Math.max(ZOOM_MIN, factor)) * 100) / 100;

function stepZoom(current: number, direction: 1 | -1): number {
  const steps = current / ZOOM_STEP;
  const next = direction > 0 ? Math.floor(steps + STEP_TOLERANCE) + 1 : Math.ceil(steps - STEP_TOLERANCE) - 1;
  return clampZoom(next * ZOOM_STEP);
}

function readZoom(key: string): number {
  try {
    const stored = Number(window.localStorage.getItem(key));
    return stored > 0 ? clampZoom(stored) : ZOOM_DEFAULT;
  } catch {
    return ZOOM_DEFAULT;
  }
}

function storeZoom(key: string, factor: number): void {
  try {
    window.localStorage.setItem(key, String(factor));
  } catch {
    return;
  }
}

function applyZoom(factor: number): void {
  const applyCssZoom = (): void => {
    document.documentElement.style.zoom = String(factor);
  };
  if (isTauri()) {
    nida.setWindowZoom(factor).catch(applyCssZoom);
  } else {
    applyCssZoom();
  }
}

export function useZoom(storageKey: 'main' | 'tray') {
  const key = `nida.zoom.${storageKey}`;
  const [zoom, setZoom] = useState(() => readZoom(key));
  const wheelTravel = useRef(0);

  const zoomIn = useCallback(() => setZoom((current) => stepZoom(current, 1)), []);
  const zoomOut = useCallback(() => setZoom((current) => stepZoom(current, -1)), []);
  const resetZoom = useCallback(() => setZoom(ZOOM_DEFAULT), []);

  useEffect(() => {
    applyZoom(zoom);
    storeZoom(key, zoom);
  }, [key, zoom]);

  useEffect(() => {
    const handleKey = (event: KeyboardEvent): void => {
      if (!(event.ctrlKey || event.metaKey) || event.altKey) {
        return;
      }
      if (event.key === '=' || event.key === '+') {
        event.preventDefault();
        zoomIn();
      } else if (event.key === '-' || event.key === '_') {
        event.preventDefault();
        zoomOut();
      } else if (event.key === '0') {
        event.preventDefault();
        resetZoom();
      }
    };
    const handleWheel = (event: WheelEvent): void => {
      if (!event.ctrlKey || event.deltaY === 0) {
        return;
      }
      event.preventDefault();
      if (Math.sign(event.deltaY) !== Math.sign(wheelTravel.current)) {
        wheelTravel.current = 0;
      }
      wheelTravel.current += event.deltaY;
      while (Math.abs(wheelTravel.current) >= WHEEL_UNITS_PER_STEP) {
        if (wheelTravel.current < 0) {
          zoomIn();
          wheelTravel.current += WHEEL_UNITS_PER_STEP;
        } else {
          zoomOut();
          wheelTravel.current -= WHEEL_UNITS_PER_STEP;
        }
      }
    };
    window.addEventListener('keydown', handleKey);
    window.addEventListener('wheel', handleWheel, { passive: false });
    return () => {
      window.removeEventListener('keydown', handleKey);
      window.removeEventListener('wheel', handleWheel);
    };
  }, [zoomIn, zoomOut, resetZoom]);

  return { zoom, zoomIn, zoomOut, resetZoom };
}

function isEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false;
  }
  const tag = target.tagName;
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target.isContentEditable;
}

export function useTabShortcuts(activeTab: TabId, setActiveTab: (tab: TabId) => void, enabled = true): void {
  useEffect(() => {
    if (!enabled) {
      return;
    }
    const handleKey = (event: KeyboardEvent): void => {
      if (event.defaultPrevented || event.isComposing || event.altKey || event.metaKey) {
        return;
      }
      if (document.querySelector('dialog[open], [role="menu"]')) {
        return;
      }
      if (event.key === 'Tab' && (event.ctrlKey || (event.shiftKey && !isEditableTarget(event.target)))) {
        event.preventDefault();
        event.stopPropagation();
        const index = TABS.findIndex((tab) => tab.id === activeTab);
        const step = event.ctrlKey && event.shiftKey ? -1 : 1;
        setActiveTab(TABS[(index + step + TABS.length) % TABS.length].id);
        return;
      }
      if (!event.ctrlKey) {
        return;
      }
      const digit = event.shiftKey ? 0 : Number(/^(?:Digit|Numpad)([1-9])$/.exec(event.code)?.[1] ?? 0);
      const target = digit === LAST_TAB_DIGIT ? TABS[TABS.length - 1] : TABS[digit - 1];
      if (target) {
        event.preventDefault();
        event.stopPropagation();
        setActiveTab(target.id);
      }
    };
    window.addEventListener('keydown', handleKey, true);
    return () => window.removeEventListener('keydown', handleKey, true);
  }, [activeTab, setActiveTab, enabled]);
}
