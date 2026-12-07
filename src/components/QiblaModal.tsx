import { useEffect, useRef } from 'react';
import { formatCoordinates } from '../lib/format';
import type { DaySchedule, LocationConfig } from '../types/nida';

interface QiblaModalProps {
  open: boolean;
  onClose: () => void;
  schedule: DaySchedule;
  location: LocationConfig;
}

const CENTER = 100;
const RING_RADIUS = 86;
const MARK_ANGLES = Array.from({ length: 12 }, (_, index) => index * 30);
const LETTERS = [
  { letter: 'N', x: CENTER, y: 30 },
  { letter: 'E', x: 174, y: 104 },
  { letter: 'S', x: CENTER, y: 178 },
  { letter: 'W', x: 26, y: 104 }
];

export function QiblaModal({ open, onClose, schedule, location }: QiblaModalProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const pointerDownInsideRef = useRef(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) {
      return;
    }
    if (open && !dialog.open) {
      if (typeof dialog.showModal === 'function') {
        dialog.showModal();
      } else {
        dialog.setAttribute('open', '');
      }
    }
    if (!open) {
      pointerDownInsideRef.current = false;
    }
    if (!open && dialog.open) {
      if (typeof dialog.close === 'function') {
        dialog.close();
      } else {
        dialog.removeAttribute('open');
      }
    }
  }, [open]);

  const bearing = `${schedule.qiblaDegrees.toFixed(1)}° ${schedule.qiblaCompass}`;

  return (
    <dialog
      ref={dialogRef}
      className="qibla-dialog"
      aria-labelledby="qibla-title"
      onClose={onClose}
      onPointerDown={(event) => {
        pointerDownInsideRef.current = event.target !== dialogRef.current;
      }}
      onPointerCancel={() => {
        pointerDownInsideRef.current = false;
      }}
      onClick={(event) => {
        const startedInside = pointerDownInsideRef.current;
        pointerDownInsideRef.current = false;
        if (event.target === dialogRef.current && !startedInside) {
          onClose();
        }
      }}
    >
      <div className="qibla-dialog-inner">
      <h2 id="qibla-title" className="screen-title">
        Qibla direction
      </h2>
      <p className="muted-text">Measured clockwise from true north.</p>
      <svg
        className="qibla-dial"
        viewBox="0 0 200 200"
        role="img"
        aria-label={`Compass dial with the Qibla at ${bearing}`}
      >
        <circle className="qibla-dial-ring" cx={CENTER} cy={CENTER} r={RING_RADIUS} />
        {MARK_ANGLES.map((angle) => (
          <line
            key={angle}
            className="qibla-dial-mark"
            x1={CENTER}
            x2={CENTER}
            y1={CENTER - RING_RADIUS}
            y2={CENTER - RING_RADIUS + (angle % 90 === 0 ? 9 : 5)}
            transform={`rotate(${angle} ${CENTER} ${CENTER})`}
          />
        ))}
        {LETTERS.map(({ letter, x, y }) => (
          <text key={letter} className="qibla-dial-letter" x={x} y={y} textAnchor="middle">
            {letter}
          </text>
        ))}
        <g transform={`rotate(${schedule.qiblaDegrees} ${CENTER} ${CENTER})`}>
          <line className="qibla-dial-needle" x1={CENTER} x2={CENTER} y1={CENTER} y2={CENTER - 62} />
          <rect className="qibla-dial-kaaba" x={CENTER - 6} y={CENTER - 74} width="12" height="12" />
        </g>
        <circle className="qibla-dial-hub" cx={CENTER} cy={CENTER} r="3" />
      </svg>
      <dl className="qibla-facts">
        <dt>Bearing</dt>
        <dd>{bearing}</dd>
        <dt>{location.city}</dt>
        <dd>{formatCoordinates(location.latitude, location.longitude)}</dd>
      </dl>
      <button type="button" className="btn" onClick={onClose}>
        Close Qibla
      </button>
      </div>
    </dialog>
  );
}
