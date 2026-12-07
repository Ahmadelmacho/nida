import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { errorMessage } from '../lib/format';
import type { SyncController } from '../lib/hooks';
import type { SyncConnectionStatus } from '../types/nida';

interface AccountModalProps {
  open: boolean;
  onClose: () => void;
  sync: SyncController;
}

function statusLabel(status: SyncConnectionStatus, pendingCount: number): string {
  switch (status) {
    case 'live':
      return pendingCount > 0 ? `Syncing ${pendingCount} change${pendingCount === 1 ? '' : 's'}…` : 'Live · synced';
    case 'syncing':
      return 'Syncing…';
    case 'connecting':
      return 'Connecting…';
    case 'offline':
      return pendingCount > 0 ? `Offline · ${pendingCount} queued` : 'Offline · saved locally';
    case 'error':
      return 'Sync paused';
    default:
      return 'Not signed in';
  }
}

function formatLastSynced(ts: number | null): string {
  if (!ts) {
    return 'Not synced yet';
  }
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 15) {
    return 'Just now';
  }
  if (diffSec < 60) {
    return `${diffSec}s ago`;
  }
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) {
    return `${diffMin}m ago`;
  }
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) {
    return `${diffHr}h ago`;
  }
  return new Date(ts).toLocaleDateString();
}

function initialsOf(name: string | null, email: string): string {
  const source = (name && name.trim()) || email.trim();
  if (!source) {
    return 'N';
  }
  const parts = source.split(/[\s@._-]+/).filter(Boolean);
  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  }
  return source.slice(0, 2).toUpperCase();
}

export function AccountModal({ open, onClose, sync }: AccountModalProps) {
  const { syncState } = sync;
  const dialogRef = useRef<HTMLDialogElement>(null);
  const pointerDownInsideRef = useRef(false);
  const wasOpenRef = useRef(false);
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [emailStep, setEmailStep] = useState<'enter_email' | 'enter_code'>('enter_email');
  const [devCodeHint, setDevCodeHint] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [localError, setLocalError] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);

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
    if (!open && dialog.open) {
      if (typeof dialog.close === 'function') {
        dialog.close();
      } else {
        dialog.removeAttribute('open');
      }
    }
  }, [open]);

  useEffect(() => {
    const justOpened = open && !wasOpenRef.current;
    wasOpenRef.current = open;
    if (justOpened && !syncState.signedIn && syncState.rememberedAccount?.email) {
      setEmail(syncState.rememberedAccount.email);
    }
    if (!open) {
      pointerDownInsideRef.current = false;
      setLocalError(null);
      setConfirmDelete(false);
    }
  }, [open, syncState.signedIn, syncState.rememberedAccount?.email]);

  useEffect(() => {
    if (syncState.signedIn) {
      setEmailStep('enter_email');
      setCode('');
      setDevCodeHint(null);
      setLocalError(null);
      setConfirmDelete(false);
    }
  }, [syncState.signedIn]);

  const sendEmailCode = async (targetEmail: string): Promise<void> => {
    const trimmed = targetEmail.trim();
    if (!trimmed) {
      setLocalError('Enter your email address.');
      return;
    }
    setBusy(true);
    setLocalError(null);
    setDevCodeHint(null);
    try {
      const response = await sync.startEmailSignIn(trimmed);
      setEmail(trimmed);
      setCode('');
      setEmailStep('enter_code');
      setDevCodeHint(response.devCode ?? null);
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not send your 6-digit code. Try again.'));
    } finally {
      setBusy(false);
    }
  };

  const handleEmailSubmit = (event: FormEvent): void => {
    event.preventDefault();
    void sendEmailCode(email);
  };

  const handleCodeSubmit = async (event: FormEvent): Promise<void> => {
    event.preventDefault();
    const digits = code.replace(/\D/g, '');
    if (digits.length !== 6) {
      setLocalError('Enter all 6 digits from your email.');
      return;
    }
    setBusy(true);
    setLocalError(null);
    try {
      await sync.verifyEmailSignIn(email, digits);
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not verify that code. Check your email and try again.'));
    } finally {
      setBusy(false);
    }
  };

  const handleGoogleSignIn = async (): Promise<void> => {
    setBusy(true);
    setLocalError(null);
    try {
      await sync.startGoogleSignIn();
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not start Google sign-in.'));
    } finally {
      setBusy(false);
    }
  };

  const handleSyncNow = async (): Promise<void> => {
    setBusy(true);
    setLocalError(null);
    try {
      await sync.syncNow();
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not sync right now.'));
    } finally {
      setBusy(false);
    }
  };

  const handleSignOut = async (): Promise<void> => {
    setBusy(true);
    setLocalError(null);
    try {
      const next = await sync.signOut();
      if (next.rememberedAccount?.email) {
        setEmail(next.rememberedAccount.email);
      }
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not sign out.'));
    } finally {
      setBusy(false);
    }
  };

  const handleForgetRemembered = async (): Promise<void> => {
    setBusy(true);
    setLocalError(null);
    try {
      await sync.forgetRemembered();
      setEmail('');
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not forget remembered account.'));
    } finally {
      setBusy(false);
    }
  };

  const handleCancelGoogleSignIn = async (): Promise<void> => {
    setBusy(true);
    setLocalError(null);
    try {
      await sync.cancelGoogleSignIn();
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not cancel Google sign-in.'));
    } finally {
      setBusy(false);
    }
  };

  const handleDeleteAccount = async (): Promise<void> => {
    if (!confirmDelete) {
      setConfirmDelete(true);
      return;
    }
    setBusy(true);
    setLocalError(null);
    try {
      await sync.deleteAccount();
      setEmail('');
      setConfirmDelete(false);
    } catch (cause) {
      setLocalError(errorMessage(cause, 'Could not delete your account.'));
    } finally {
      setBusy(false);
    }
  };

  const displayError = localError || syncState.error;

  return (
    <dialog
      ref={dialogRef}
      className="account-dialog"
      aria-labelledby="account-title"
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
      <div className="account-dialog-inner">
      <div className="account-head">
        <div>
          <h2 id="account-title" className="screen-title">
            {syncState.signedIn ? 'Nida Sync' : 'Sign in to Nida'}
          </h2>
          <p className="muted-text account-sub">
            {syncState.signedIn
              ? 'Tracked prayers and shared preferences stay synced in real time across your devices.'
              : 'Sync tracked prayers and preferences across Windows, Android, and future devices. Always free.'}
          </p>
        </div>
        <button type="button" className="btn btn-quiet" aria-label="Close account dialog" onClick={onClose}>
          Close
        </button>
      </div>

      {displayError && (
        <p className="notice notice-error" role="alert">
          {displayError}
        </p>
      )}

      {syncState.signedIn && syncState.user ? (
        <div className="account-body">
          <div className="account-profile-card">
            <span className="account-avatar" aria-hidden="true">
              {initialsOf(syncState.user.name, syncState.user.email)}
            </span>
            <div className="account-profile-meta">
              <strong>{syncState.user.name || syncState.user.email}</strong>
              {syncState.user.name && <span className="muted-text">{syncState.user.email}</span>}
              <div className="account-status-row">
                <span className={`sync-dot sync-dot-${syncState.status}`} aria-hidden="true" />
                <span>{statusLabel(syncState.status, syncState.pendingCount)}</span>
                <span className="muted-text">· {formatLastSynced(syncState.lastSyncedAtMs)}</span>
              </div>
            </div>
            <span className="account-provider-pill">
              {syncState.user.provider === 'google' ? 'Google' : 'Email'}
            </span>
          </div>

          <p className="account-note muted-text">
            Synced: prayer tracker, location, calculation method, prayer rules, voices, theme, and time format. Device
            volume and Windows tray flags stay local.
          </p>

          <div className="account-actions">
            <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void handleSyncNow()}>
              {busy ? 'Syncing…' : 'Sync now'}
            </button>
            <button type="button" className="btn" disabled={busy} onClick={() => void handleSignOut()}>
              Sign out
            </button>
          </div>
          <p className="account-hint muted-text">
            Signing out keeps your local data intact and remembers your email here so you know which account you used.
          </p>

          <div className="account-danger">
            {confirmDelete ? (
              <div className="account-danger-confirm">
                <p>Permanently erase your cloud synced prayers and account?</p>
                <div className="account-actions">
                  <button
                    type="button"
                    className="btn btn-danger"
                    disabled={busy}
                    onClick={() => void handleDeleteAccount()}
                  >
                    Yes, delete cloud account
                  </button>
                  <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => setConfirmDelete(false)}>
                    Cancel
                  </button>
                </div>
              </div>
            ) : (
              <button
                type="button"
                className="btn btn-quiet account-delete-trigger"
                disabled={busy}
                onClick={() => setConfirmDelete(true)}
              >
                Delete account and cloud data
              </button>
            )}
          </div>
        </div>
      ) : (
        <div className="account-body">
          {syncState.rememberedAccount && emailStep === 'enter_email' && (
            <div className="remembered-card" role="status">
              <div className="remembered-meta">
                <span className="muted-text">Last signed in with {syncState.rememberedAccount.provider === 'google' ? 'Google' : 'email'}</span>
                <strong>{syncState.rememberedAccount.email}</strong>
              </div>
              <div className="remembered-actions">
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={busy || syncState.googleAuthPending}
                  onClick={() => {
                    if (syncState.rememberedAccount?.provider === 'google') {
                      void handleGoogleSignIn();
                    } else if (syncState.rememberedAccount?.email) {
                      void sendEmailCode(syncState.rememberedAccount.email);
                    }
                  }}
                >
                  Continue
                </button>
                <button
                  type="button"
                  className="btn btn-quiet"
                  disabled={busy}
                  onClick={() => void handleForgetRemembered()}
                >
                  Forget
                </button>
              </div>
            </div>
          )}

          {syncState.googleAuthPending ? (
            <div className="google-waiting">
              <p>Complete Google sign-in in your browser. Nida will reconnect automatically.</p>
              <button
                type="button"
                className="btn"
                disabled={busy}
                onClick={() => void handleCancelGoogleSignIn()}
              >
                Cancel Google sign-in
              </button>
            </div>
          ) : (
            <button
              type="button"
              className="btn account-google-btn"
              disabled={busy}
              onClick={() => void handleGoogleSignIn()}
            >
              <svg width="15" height="15" viewBox="0 0 24 24" aria-hidden="true">
                <path
                  fill="currentColor"
                  d="M21.8 12.23c0-.72-.06-1.41-.18-2.08H12v3.94h5.49a4.7 4.7 0 0 1-2.04 3.08v2.56h3.3c1.93-1.78 3.05-4.4 3.05-7.5zM12 22c2.76 0 5.07-.91 6.76-2.47l-3.3-2.56c-.91.61-2.08.98-3.46.98-2.66 0-4.92-1.8-5.73-4.21H2.86v2.64A10.2 10.2 0 0 0 12 22zm-5.73-8.26A6.14 6.14 0 0 1 5.95 12c0-.6.11-1.18.32-1.74V7.62H2.86A10.2 10.2 0 0 0 1.8 12c0 1.65.4 3.21 1.06 4.38l3.41-2.64zM12 6.05c1.5 0 2.85.52 3.91 1.53l2.93-2.93C17.06 2.99 14.76 2 12 2A10.2 10.2 0 0 0 2.86 7.62l3.41 2.64C7.08 7.85 9.34 6.05 12 6.05z"
                />
              </svg>
              Continue with Google
            </button>
          )}

          <div className="account-divider" aria-hidden="true">
            <span>or sign in with a 6-digit email code</span>
          </div>

          {emailStep === 'enter_email' ? (
            <form className="account-form" onSubmit={handleEmailSubmit}>
              <label className="field">
                <span className="field-label">Email address</span>
                <input
                  id="account-email"
                  name="email"
                  type="email"
                  autoComplete="email"
                  className="field-control"
                  placeholder="you@example.com"
                  value={email}
                  disabled={busy}
                  onChange={(event) => setEmail(event.target.value)}
                />
              </label>
              <button type="submit" className="btn btn-primary" disabled={busy || !email.trim()}>
                {busy ? 'Sending code…' : 'Send 6-digit code'}
              </button>
            </form>
          ) : (
            <form className="account-form" onSubmit={(event) => void handleCodeSubmit(event)}>
              <p className="muted-text">
                Enter the 6-digit code sent to <strong>{email}</strong>.
              </p>
              {devCodeHint && (
                <p className="notice" role="status">
                  Dev mode code: <strong className="numeric">{devCodeHint}</strong>
                </p>
              )}
              <label className="field">
                <span className="field-label">6-digit verification code</span>
                <input
                  id="account-otp"
                  name="code"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  className="field-control otp-input numeric"
                  placeholder="000000"
                  value={code}
                  disabled={busy}
                  onChange={(event) => setCode(event.target.value.replace(/\D/g, '').slice(0, 6))}
                />
              </label>
              <div className="account-actions">
                <button type="submit" className="btn btn-primary" disabled={busy || code.length !== 6}>
                  {busy ? 'Verifying…' : 'Verify and sign in'}
                </button>
                <button
                  type="button"
                  className="btn"
                  disabled={busy}
                  onClick={() => void sendEmailCode(email)}
                >
                  Resend code
                </button>
                <button
                  type="button"
                  className="btn btn-quiet"
                  disabled={busy}
                  onClick={() => {
                    setEmailStep('enter_email');
                    setCode('');
                    setLocalError(null);
                  }}
                >
                  Change email
                </button>
              </div>
            </form>
          )}

          <p className="account-hint muted-text">
            Your session stays signed in automatically. Nida remains completely usable offline without an account.
          </p>
        </div>
      )}
      </div>
    </dialog>
  );
}
