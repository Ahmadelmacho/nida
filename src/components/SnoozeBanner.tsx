import { useNow } from '../lib/hooks';
import type { ActiveSnooze } from '../types/nida';

interface SnoozeBannerProps {
  snoozes: ActiveSnooze[];
  onCancel: (id: string) => void;
  compact?: boolean;
}

function formatRemaining(dueAtMs: number, nowMs: number): string {
  const totalSeconds = Math.max(0, Math.ceil((dueAtMs - nowMs) / 1000));
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  if (hours > 0) {
    return `${hours}h ${String(minutes).padStart(2, '0')}m ${String(seconds).padStart(2, '0')}s`;
  }
  if (minutes > 0) {
    return `${minutes}m ${String(seconds).padStart(2, '0')}s`;
  }
  return `${seconds}s`;
}

export function SnoozeBanner({ snoozes, onCancel, compact = false }: SnoozeBannerProps) {
  const now = useNow(1000);

  if (snoozes.length === 0) {
    return null;
  }

  return (
    <section
      className={compact ? 'snooze-banner snooze-banner-compact' : 'snooze-banner'}
      role="status"
      aria-label="Active snoozes"
    >
      <ul className="snooze-list">
        {snoozes.map((snooze) => {
          const remaining = formatRemaining(snooze.dueAtMs, now);
          return (
            <li key={snooze.id} className="snooze-row">
              <span className="snooze-text numeric">
                {compact ? `${snooze.prayerName} · ${remaining}` : `Snoozed: ${snooze.prayerName} in ${remaining}`}
              </span>
              <button
                type="button"
                className="btn btn-quiet snooze-cancel"
                aria-label={`Cancel ${snooze.prayerName} snooze`}
                onClick={() => onCancel(snooze.id)}
              >
                Cancel
              </button>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
