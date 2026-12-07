import type { UpdateProgress, UpdateStatus } from '../types/nida';

export type UpdateCheck =
  | { phase: 'idle' }
  | { phase: 'checking' }
  | { phase: 'done'; status: UpdateStatus }
  | { phase: 'failed'; message: string };

export interface UpdateInstallState {
  busy: boolean;
  installed: boolean;
  restartRequired: boolean;
  note: string;
  failed: boolean;
  progress: UpdateProgress | null;
}

export const IDLE_UPDATE_INSTALL: UpdateInstallState = {
  busy: false,
  installed: false,
  restartRequired: false,
  note: '',
  failed: false,
  progress: null
};

export function formatBytes(bytes: number): string {
  if (bytes < 1024) {
    return `${bytes} B`;
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(0)} KB`;
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatProgressLabel(progress: UpdateProgress | null): string {
  if (!progress) {
    return 'Preparing download…';
  }
  if (progress.phase === 'installing') {
    return 'Installing update…';
  }
  if (progress.phase === 'launched') {
    return 'Opening Nida installer…';
  }
  if (progress.phase === 'ready') {
    return 'Update ready to restart.';
  }
  if (progress.totalBytes && progress.totalBytes > 0) {
    const pct = progress.percent ?? Math.min(100, Math.round((progress.downloadedBytes * 100) / progress.totalBytes));
    return `Downloading ${formatBytes(progress.downloadedBytes)} of ${formatBytes(progress.totalBytes)} (${pct}%)`;
  }
  if (progress.downloadedBytes > 0) {
    return `Downloading ${formatBytes(progress.downloadedBytes)}…`;
  }
  return 'Starting download…';
}

export function updateSummary(check: UpdateCheck): string {
  if (check.phase === 'checking') {
    return 'Checking for updates…';
  }
  if (check.phase === 'failed') {
    return check.message;
  }
  if (check.phase === 'done') {
    const { available, currentVersion, latestVersion } = check.status;
    return available
      ? `Version ${latestVersion ?? 'newer'} is available. You have ${currentVersion}.`
      : `Nida ${currentVersion} is up to date.`;
  }
  return 'Updates have not been checked in this session.';
}
