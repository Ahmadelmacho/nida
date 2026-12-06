import { useState } from 'react';
import { formatCountdown, splitCountdown } from '../lib/format';

interface OdometerClockProps {
  totalSeconds: number;
  size?: 'hero' | 'compact';
}

function Reel({ digit }: { digit: string }) {
  const [faces, setFaces] = useState({ current: digit, previous: digit, turn: 0 });
  if (faces.current !== digit) {
    setFaces({ current: digit, previous: faces.current, turn: faces.turn + 1 });
  }
  const rolled = faces.turn > 0;
  return (
    <span className="odometer-reel">
      <span key={faces.turn} className={rolled ? 'odometer-face odometer-face-in' : 'odometer-face'}>
        {faces.current}
      </span>
      {rolled && (
        <span key={`out-${faces.turn}`} className="odometer-face odometer-face-out">
          {faces.previous}
        </span>
      )}
    </span>
  );
}

export function OdometerClock({ totalSeconds, size = 'hero' }: OdometerClockProps) {
  const { hours, minutes, seconds } = splitCountdown(totalSeconds);
  const groups = [
    ...(hours > 0 ? [{ unit: 'h', digits: String(hours) }] : []),
    { unit: 'm', digits: String(minutes).padStart(2, '0') },
    { unit: 's', digits: String(seconds).padStart(2, '0') }
  ];
  return (
    <span className={`odometer odometer-${size}`} role="timer" aria-label={formatCountdown(totalSeconds)}>
      {groups.map((group) => (
        <span key={group.unit} className="odometer-group" aria-hidden="true">
          {group.digits.split('').map((digit, index) => (
            <Reel key={`${group.digits.length}-${index}`} digit={digit} />
          ))}
          <span className="odometer-unit">{group.unit}</span>
        </span>
      ))}
    </span>
  );
}
