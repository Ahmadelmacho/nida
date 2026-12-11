import { useEffect, useMemo, useRef } from 'react';
import nidaLogo from '../assets/nida-logo.png';
import { openExternalUrl } from '../lib/tauri';
import { formatBytes, formatProgressLabel, parseReleaseNotes } from '../lib/updates';
import type { UpdateInstallState } from '../lib/updates';
import type { UpdateStatus } from '../types/nida';

const RELEASES_URL = 'https://github.com/Ahmadelmacho/nida/releases/latest';

export function ReleaseNotesList({ notes }: { notes: string | null | undefined }) {
  const items = useMemo(() => parseReleaseNotes(notes), [notes]);
  if (items.length === 0) {
    return null;
  }
  return (
    <ul className="update-notes-list">
      {items.map((item, index) => (
        <li key={`${item.title ?? ''}-${item.text}-${index}`}>
          {item.title ? (
            <>
              <strong>{item.title}:</strong> {item.text}
            </>
          ) : (
            item.text
          )}
        </li>
      ))}
    </ul>
  );
}

interface UpdateModalProps {
  open: boolean;
  onClose: () => void;
  status: UpdateStatus | null;
  install: UpdateInstallState;
  onInstall: () => void;
  onRestart: () => void;
}

export function UpdateModal({ open, onClose, status, install, onInstall, onRestart }: UpdateModalProps) {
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

  const releaseUrl = status?.releaseUrl || RELEASES_URL;
  const percent = install.progress?.percent ?? null;

  return (
    <dialog
      ref={dialogRef}
      className="update-dialog"
      aria-labelledby="update-dialog-title"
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
      <div className="update-dialog-inner">
        <div className="update-dialog-head">
          <div className="update-dialog-brand">
            <img src={nidaLogo} alt="" className="update-dialog-icon" width={36} height={36} />
            <div>
              <h2 id="update-dialog-title" className="screen-title">
                {status?.available
                  ? `Nida ${status.latestVersion ?? 'update'} is ready`
                  : 'Nida is up to date'}
              </h2>
              <p className="muted-text update-dialog-sub numeric">
                {status?.available
                  ? `v${status.currentVersion} → v${status.latestVersion ?? 'latest'}${
                      status.assetSizeBytes ? ` · ${formatBytes(status.assetSizeBytes)}` : ''
                    }`
                  : status
                    ? `Current version: v${status.currentVersion}`
                    : 'No update details loaded.'}
              </p>
            </div>
          </div>
          <button type="button" className="btn btn-quiet" aria-label="Close update dialog" onClick={onClose}>
            Close
          </button>
        </div>

        {parseReleaseNotes(status?.notes).length > 0 && (
          <div className="update-dialog-notes">
            <strong className="update-notes-heading">What is new</strong>
            <ReleaseNotesList notes={status?.notes} />
          </div>
        )}

        {install.busy && (
          <div className="update-progress-box" role="status" aria-live="polite">
            <div className="update-progress-track" aria-hidden="true">
              <div
                className={percent === null ? 'update-progress-fill update-progress-indeterminate' : 'update-progress-fill'}
                style={percent === null ? undefined : { width: `${percent}%` }}
              />
            </div>
            <p className="muted-text numeric">{formatProgressLabel(install.progress)}</p>
          </div>
        )}

        {!install.busy && install.note && (
          <p
            className={install.failed ? 'notice notice-error' : 'notice'}
            role={install.failed ? 'alert' : 'status'}
          >
            {install.note}
          </p>
        )}

        <div className="update-dialog-actions">
          {install.installed && install.restartRequired ? (
            <button type="button" className="btn btn-primary" onClick={onRestart}>
              Restart Nida now
            </button>
          ) : status?.available && !install.installed ? (
            <button type="button" className="btn btn-primary" disabled={install.busy} onClick={onInstall}>
              {install.busy ? 'Updating…' : 'Download & install'}
            </button>
          ) : null}
          <button
            type="button"
            className="btn btn-quiet"
            onClick={() => openExternalUrl(releaseUrl).catch(() => undefined)}
          >
            View on GitHub
          </button>
          <button type="button" className="btn btn-quiet" onClick={onClose}>
            {install.installed ? 'Later' : 'Dismiss'}
          </button>
        </div>
      </div>
    </dialog>
  );
}
