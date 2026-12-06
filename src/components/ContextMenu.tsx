import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { FocusEvent as ReactFocusEvent, KeyboardEvent as ReactKeyboardEvent } from 'react';

export type ContextMenuEntry =
  | {
      type: 'item';
      id: string;
      label: string;
      active?: boolean;
      onSelect: () => void;
    }
  | {
      type: 'divider';
      id: string;
    };

interface ContextMenuProps {
  open: boolean;
  x: number;
  y: number;
  items: ContextMenuEntry[];
  onClose: () => void;
}

const EDGE_MARGIN = 6;
const MENU_ITEM_SELECTOR = '[role="menuitem"], [role="menuitemradio"]';

export function isEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false;
  }
  if (target.isContentEditable) {
    return true;
  }
  const tag = target.tagName;
  if (tag === 'TEXTAREA') {
    return true;
  }
  if (tag === 'INPUT') {
    const type = (target as HTMLInputElement).type;
    return type !== 'checkbox' && type !== 'radio' && type !== 'button' && type !== 'submit' && type !== 'range';
  }
  return false;
}

export function shouldBypassContextMenu(target: EventTarget | null): boolean {
  return (
    isEditableTarget(target) ||
    Boolean(window.getSelection()?.toString().trim()) ||
    Boolean(document.querySelector('dialog[open]'))
  );
}

export function ContextMenu({ open, x, y, items, onClose }: ContextMenuProps) {
  const menuRef = useRef<HTMLDivElement>(null);
  const previousFocusRef = useRef<HTMLElement | null>(null);
  const [coords, setCoords] = useState({ left: x, top: y });

  useLayoutEffect(() => {
    if (!open) {
      return;
    }
    const element = menuRef.current;
    if (!element) {
      setCoords({ left: x, top: y });
      return;
    }
    const rect = element.getBoundingClientRect();
    const maxLeft = Math.max(EDGE_MARGIN, window.innerWidth - rect.width - EDGE_MARGIN);
    const maxTop = Math.max(EDGE_MARGIN, window.innerHeight - rect.height - EDGE_MARGIN);
    setCoords({
      left: Math.max(EDGE_MARGIN, Math.min(x, maxLeft)),
      top: Math.max(EDGE_MARGIN, Math.min(y, maxTop))
    });
  }, [open, x, y, items.length]);

  useEffect(() => {
    if (!open) {
      return;
    }
    const handlePointerDown = (event: MouseEvent): void => {
      if (menuRef.current && !menuRef.current.contains(event.target as Node)) {
        onClose();
      }
    };
    const handleKeyDown = (event: KeyboardEvent): void => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        const prior = previousFocusRef.current;
        previousFocusRef.current = null;
        onClose();
        if (prior?.isConnected) {
          prior.focus();
        }
      }
    };
    const handleDismiss = (): void => onClose();

    window.addEventListener('mousedown', handlePointerDown, true);
    window.addEventListener('keydown', handleKeyDown, true);
    window.addEventListener('resize', handleDismiss);
    window.addEventListener('blur', handleDismiss);
    return () => {
      window.removeEventListener('mousedown', handlePointerDown, true);
      window.removeEventListener('keydown', handleKeyDown, true);
      window.removeEventListener('resize', handleDismiss);
      window.removeEventListener('blur', handleDismiss);
    };
  }, [open, onClose]);

  useEffect(() => {
    if (!open) {
      previousFocusRef.current = null;
      return;
    }
    previousFocusRef.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const first = menuRef.current?.querySelector<HTMLButtonElement>(MENU_ITEM_SELECTOR);
    first?.focus();
  }, [open]);

  if (!open) {
    return null;
  }

  const handleMenuKeyDown = (event: ReactKeyboardEvent<HTMLDivElement>): void => {
    if (event.key === 'Tab') {
      onClose();
      return;
    }
    const buttons = Array.from(menuRef.current?.querySelectorAll<HTMLButtonElement>(MENU_ITEM_SELECTOR) ?? []);
    if (buttons.length === 0) {
      return;
    }
    const currentIndex = buttons.indexOf(document.activeElement as HTMLButtonElement);
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      buttons[(currentIndex + 1 + buttons.length) % buttons.length]?.focus();
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      buttons[(currentIndex - 1 + buttons.length) % buttons.length]?.focus();
    } else if (event.key === 'Home') {
      event.preventDefault();
      buttons[0]?.focus();
    } else if (event.key === 'End') {
      event.preventDefault();
      buttons[buttons.length - 1]?.focus();
    }
  };

  const handleMenuBlur = (event: ReactFocusEvent<HTMLDivElement>): void => {
    const nextTarget = event.relatedTarget as Node | null;
    if (nextTarget && menuRef.current?.contains(nextTarget)) {
      return;
    }
    onClose();
  };

  return (
    <div
      ref={menuRef}
      className="context-menu"
      role="menu"
      aria-label="Nida actions"
      tabIndex={-1}
      style={{ left: `${coords.left}px`, top: `${coords.top}px` }}
      onKeyDown={handleMenuKeyDown}
      onBlur={handleMenuBlur}
    >
      {items.map((entry) => {
        if (entry.type === 'divider') {
          return <hr key={entry.id} className="context-menu-divider" />;
        }
        const isRadio = entry.active !== undefined;
        return (
          <button
            key={entry.id}
            type="button"
            role={isRadio ? 'menuitemradio' : 'menuitem'}
            aria-checked={isRadio ? Boolean(entry.active) : undefined}
            className="context-menu-item"
            data-active={entry.active ? 'true' : undefined}
            onClick={() => {
              onClose();
              entry.onSelect();
            }}
          >
            <span>{entry.label}</span>
            {entry.active && (
              <svg
                className="context-menu-check"
                width="12"
                height="12"
                viewBox="0 0 12 12"
                fill="none"
                aria-hidden="true"
              >
                <path
                  d="M2.25 6.25 L4.75 8.75 L9.75 3.25"
                  stroke="currentColor"
                  strokeWidth="1.6"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
              </svg>
            )}
          </button>
        );
      })}
    </div>
  );
}
