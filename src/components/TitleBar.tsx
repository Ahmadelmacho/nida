import { useEffect, useRef } from 'react';
import type { CSSProperties, KeyboardEvent as ReactKeyboardEvent, WheelEvent as ReactWheelEvent } from 'react';
import nidaLogo from '../assets/nida-logo.png';
import type { ResolvedMode } from '../lib/hooks';
import { TABS } from '../lib/tabs';
import type { TabId } from '../lib/tabs';
import { windowControls } from '../lib/tauri';
import type { SyncStatePayload } from '../types/nida';

export { TABS };
export type { TabId };

interface TitleBarProps {
  tab: TabId;
  onTabChange: (tab: TabId) => void;
  showNav: boolean;
  placeLabel: string;
  mode: ResolvedMode;
  onToggleTheme: () => void;
  syncState?: SyncStatePayload;
  onOpenAccount?: () => void;
  availableUpdateVersion?: string | null;
  onOpenUpdate?: () => void;
}

export function TitleBar({
  tab,
  onTabChange,
  showNav,
  placeLabel,
  mode,
  onToggleTheme,
  syncState,
  onOpenAccount,
  availableUpdateVersion,
  onOpenUpdate
}: TitleBarProps) {
  const navRef = useRef<HTMLDivElement>(null);
  const activeIndex = Math.max(
    0,
    TABS.findIndex((item) => item.id === tab)
  );
  const otherPalette = mode === 'dark' ? 'Light' : 'Dark';

  useEffect(() => {
    if (!showNav) {
      return;
    }
    const activeBtn = navRef.current?.querySelector<HTMLButtonElement>('[aria-current="page"]');
    activeBtn?.scrollIntoView?.({ inline: 'nearest', block: 'nearest' });
  }, [showNav, tab]);

  const handleNavWheel = (event: ReactWheelEvent<HTMLDivElement>): void => {
    if (event.ctrlKey || event.deltaY === 0) {
      return;
    }
    event.currentTarget.scrollLeft += event.deltaY;
  };

  const handleNavKeyDown = (event: ReactKeyboardEvent<HTMLElement>): void => {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') {
      return;
    }
    event.preventDefault();
    const step = event.key === 'ArrowRight' ? 1 : -1;
    const nextTab = TABS[(activeIndex + step + TABS.length) % TABS.length];
    onTabChange(nextTab.id);
  };

  return (
    <header className="titlebar" data-tauri-drag-region>
      <div className="titlebar-left" data-tauri-drag-region>
        <img
          src={nidaLogo}
          alt=""
          className="titlebar-logo"
          width={24}
          height={24}
          draggable={false}
          data-tauri-drag-region
        />
        <p className="wordmark" data-tauri-drag-region>
          Nida
          <span className="arabic wordmark-arabic" lang="ar" dir="rtl" data-tauri-drag-region>
            نداء
          </span>
        </p>
      </div>
      {showNav ? (
        <div ref={navRef} className="app-nav" onWheel={handleNavWheel}>
          <nav
            className="nav-pill"
            aria-label="Sections"
            onKeyDown={handleNavKeyDown}
            style={{ '--nav-index': activeIndex, '--nav-count': TABS.length } as CSSProperties}
          >
            <span className="nav-thumb" aria-hidden="true" />
            {TABS.map((item) => (
              <button
                key={item.id}
                type="button"
                className="nav-item"
                aria-current={item.id === tab ? 'page' : undefined}
                onClick={() => onTabChange(item.id)}
              >
                {item.label}
              </button>
            ))}
          </nav>
        </div>
      ) : (
        <span className="titlebar-drag" data-tauri-drag-region />
      )}
      <div className="titlebar-right" data-tauri-drag-region>
        {placeLabel && (
          <p className="titlebar-place" data-tauri-drag-region>
            {placeLabel}
          </p>
        )}
        {availableUpdateVersion && onOpenUpdate && (
          <button
            type="button"
            className="btn update-pill-btn"
            aria-label={`Update to Nida ${availableUpdateVersion}`}
            onClick={onOpenUpdate}
          >
            <span className="update-pill-dot" aria-hidden="true" />
            <span>Update {availableUpdateVersion}</span>
          </button>
        )}
        {onOpenAccount && (
          <button
            type="button"
            className="btn account-trigger"
            aria-label={syncState?.signedIn && syncState.user ? `Account: ${syncState.user.email}` : 'Sign in to sync'}
            onClick={onOpenAccount}
          >
            {syncState?.signedIn && syncState.user ? (
              <>
                <span className={`sync-dot sync-dot-${syncState.status}`} aria-hidden="true" />
                <span className="account-trigger-label">{syncState.user.email.split('@')[0]}</span>
              </>
            ) : (
              'Sign in'
            )}
          </button>
        )}
        <button
          type="button"
          className="btn theme-toggle"
          aria-label={`Switch to ${otherPalette} theme`}
          onClick={onToggleTheme}
        >
          {mode === 'dark' ? (
            <svg className="btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8Z" />
            </svg>
          ) : (
            <svg className="btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="4" />
              <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
            </svg>
          )}
          <span>{mode === 'dark' ? 'Dark' : 'Light'}</span>
        </button>
        <div className="window-controls titlebar-controls">
          <button type="button" className="window-control" aria-label="Minimize" onClick={windowControls.minimize}>
            <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
              <path d="M0 5.5 H10" stroke="currentColor" strokeWidth="1" />
            </svg>
          </button>
          <button
            type="button"
            className="window-control"
            aria-label="Maximize"
            onClick={windowControls.toggleMaximize}
          >
            <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
              <rect x="0.5" y="0.5" width="9" height="9" fill="none" stroke="currentColor" strokeWidth="1" />
            </svg>
          </button>
          <button
            type="button"
            className="window-control window-control-close"
            aria-label="Close to tray"
            onClick={windowControls.closeToTray}
          >
            <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
              <path d="M0.5 0.5 L9.5 9.5 M9.5 0.5 L0.5 9.5" stroke="currentColor" strokeWidth="1" />
            </svg>
          </button>
        </div>
      </div>
    </header>
  );
}
