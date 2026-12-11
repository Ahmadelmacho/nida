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

export interface ReleaseNoteItem {
  title?: string;
  text: string;
}

const SKIPPED_SECTIONS = new Set(['downloads', 'download', 'checksums', 'assets', 'full changelog', 'installation']);
const REDUNDANT_HEADINGS = new Set([
  "what's changed",
  'whats changed',
  "what's new",
  'what is new',
  'changes',
  'release notes'
]);

function stripInlineMarkdown(text: string): string {
  return text
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
    .replace(/__([^_]+)__/g, '$1')
    .replace(/(^|[\s(])\*([^*]+)\*(?=[\s).,!?:;]|$)/g, '$1$2')
    .replace(/\s+/g, ' ')
    .trim();
}

export function parseReleaseNotes(raw: string | null | undefined): ReleaseNoteItem[] {
  if (!raw) {
    return [];
  }
  const items: ReleaseNoteItem[] = [];
  let skippedHeadingLevel: number | null = null;
  let pendingHeading: string | null = null;
  let inBullet = false;

  const flushPendingHeading = (): void => {
    if (pendingHeading) {
      items.push({ text: pendingHeading });
      pendingHeading = null;
    }
  };

  for (const rawLine of raw.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line) {
      inBullet = false;
      continue;
    }

    const headingMatch = line.match(/^(#{1,6})\s+(.+)$/);
    if (headingMatch) {
      inBullet = false;
      const level = headingMatch[1].length;
      const headingText = stripInlineMarkdown(headingMatch[2]);
      const normalized = headingText.toLowerCase();

      if (skippedHeadingLevel !== null) {
        if (level > skippedHeadingLevel) {
          continue;
        }
        skippedHeadingLevel = null;
      }

      flushPendingHeading();

      if (SKIPPED_SECTIONS.has(normalized)) {
        skippedHeadingLevel = level;
        continue;
      }
      if (!REDUNDANT_HEADINGS.has(normalized) && headingText) {
        pendingHeading = headingText;
      }
      continue;
    }

    if (skippedHeadingLevel !== null) {
      continue;
    }

    if (/^(?:\*\*)?full changelog(?:\*\*)?\s*:/i.test(line)) {
      inBullet = false;
      continue;
    }

    const bulletMatch = line.match(/^[-*+•]\s+(.+)$/);
    if (bulletMatch) {
      pendingHeading = null;
      inBullet = true;
      const content = bulletMatch[1].trim();
      const leadMatch = content.match(/^\*\*([^*]+?)\*\*:?\s*(.*)$/);
      if (leadMatch) {
        const title = stripInlineMarkdown(leadMatch[1]).replace(/:$/, '').trim();
        const text = stripInlineMarkdown(leadMatch[2]);
        if (title && text) {
          items.push({ title, text });
          continue;
        }
        if (title) {
          items.push({ text: title });
          continue;
        }
      }

      const cleaned = stripInlineMarkdown(content);
      if (cleaned) {
        items.push({ text: cleaned });
      }
      continue;
    }

    const cleaned = stripInlineMarkdown(line);
    if (!cleaned) {
      continue;
    }
    if (inBullet && items.length > 0) {
      const last = items[items.length - 1];
      last.text = `${last.text} ${cleaned}`;
      continue;
    }

    pendingHeading = null;
    items.push({ text: cleaned });
  }

  flushPendingHeading();
  return items;
}

export function formatReleaseHighlight(raw: string | null | undefined): string | null {
  const items = parseReleaseNotes(raw);
  if (items.length === 0) {
    return null;
  }
  const lead = items[0].title ?? items[0].text;
  return items.length > 1 ? `${lead} (+${items.length - 1} more)` : lead;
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
