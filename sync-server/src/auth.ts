import {
  constantTimeEqual,
  generateSixDigitCode,
  hmacSha256,
  randomToken,
  sha256Base64Url,
  signAccessToken,
  verifyAccessToken
} from './crypto';
import { sendOtpEmail } from './email';
import type { AccessTokenClaims, AuthProvider, Env, SessionInfo, UserProfile } from './types';

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const OTP_TTL_MS = 10 * 60 * 1000;
const OTP_MAX_ATTEMPTS = 5;
const OAUTH_STATE_TTL_MS = 10 * 60 * 1000;
const OAUTH_EXCHANGE_TTL_MS = 2 * 60 * 1000;
const SESSION_TTL_MS = 365 * 24 * 60 * 60 * 1000;
const REFRESH_GRACE_MS = 60 * 1000;
const ACCESS_TOKEN_TTL_SECONDS = 60 * 60;
const RATE_WINDOW_MS = 15 * 60 * 1000;
export const DAILY_WINDOW_MS = 24 * 60 * 60 * 1000;
export const OTP_GLOBAL_DAILY_BUCKET = 'otp:global:daily';
export const OTP_GLOBAL_DAILY_LIMIT = 280;

interface UserRow {
  id: string;
  email: string;
  name: string | null;
  google_sub: string | null;
}

interface SessionRow {
  id: string;
  user_id: string;
  token_hash: string;
  previous_token_hash: string | null;
  rotated_at_ms: number | null;
  provider: string;
  device_name: string;
  platform: string;
  expires_at_ms: number;
}

export interface AuthenticatedSession {
  claims: AccessTokenClaims;
  sessionExpiresAtMs: number;
}

export function normalizeEmail(raw: string): string | null {
  const cleaned = raw.trim().toLowerCase();
  if (!cleaned || cleaned.length > 254 || !EMAIL_RE.test(cleaned)) {
    return null;
  }
  return cleaned;
}

export function normalizeIpForRateLimit(rawIp: string): string {
  const ip = rawIp.trim().toLowerCase();
  if (!ip) {
    return 'unknown';
  }
  if (ip.includes(':')) {
    const expanded = expandIpv6Prefix(ip);
    if (expanded) {
      return `v6:${expanded}`;
    }
  }
  return `v4:${ip}`;
}

function expandIpv6Prefix(ip: string): string | null {
  const withoutZone = ip.split('%')[0];
  const halves = withoutZone.split('::');
  if (halves.length > 2) {
    return null;
  }
  const left = halves[0] ? halves[0].split(':') : [];
  const right = halves.length === 2 && halves[1] ? halves[1].split(':') : [];
  const missing = 8 - (left.length + right.length);
  if (missing < 0) {
    return null;
  }
  const full = [...left, ...Array<string>(missing).fill('0'), ...right].map((part) =>
    part.padStart(4, '0')
  );
  if (full.length < 4) {
    return null;
  }
  return full.slice(0, 4).join(':');
}

export function isAllowedRedirectUri(raw: string): boolean {
  if (raw === 'nida://auth/callback') {
    return true;
  }
  try {
    const parsed = new URL(raw);
    if (parsed.protocol !== 'http:') {
      return false;
    }
    if (parsed.hostname !== '127.0.0.1' && parsed.hostname !== 'localhost') {
      return false;
    }
    const port = Number(parsed.port);
    if (!Number.isInteger(port) || port < 1024 || port > 65535) {
      return false;
    }
    if (parsed.pathname !== '/callback' || parsed.username || parsed.password || parsed.hash) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

function sanitizeLabel(raw: unknown, fallback: string, maxLen = 64): string {
  if (typeof raw !== 'string') {
    return fallback;
  }
  const trimmed = raw.trim().replace(/[\r\n\t]+/g, ' ');
  return trimmed ? trimmed.slice(0, maxLen) : fallback;
}

function jsonError(message: string, status: number): Response {
  return Response.json({ error: message }, { status });
}

function htmlPage(title: string, heading: string, body: string, status = 200): Response {
  const html = `<!doctype html>
<html lang="en">
  <head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width,initial-scale=1" />
    <meta name="theme-color" content="#111110" />
    <meta name="robots" content="noindex, nofollow" />
    <link rel="icon" type="image/png" href="/favicon.png" />
    <link rel="apple-touch-icon" href="/apple-touch-icon.png" />
    <title>${title}</title>
    <style>
      body{margin:0;min-height:100vh;display:grid;place-items:center;background:#111110;color:#f3f0e8;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;padding:24px;}
      .card{max-width:420px;width:100%;background:#181715;border:1px solid #2a2724;border-radius:10px;padding:28px;text-align:center;}
      .brand{color:#de9f48;font-weight:600;margin:0 0 8px;font-size:14px;}
      h1{margin:0 0 10px;font-size:20px;font-weight:600;}
      p{margin:0;color:#b3ada1;font-size:14px;line-height:1.5;}
    </style>
  </head>
  <body>
    <div class="card">
      <p class="brand">Nida · نداء</p>
      <h1>${heading}</h1>
      <p>${body}</p>
    </div>
  </body>
</html>`;
  return new Response(html, {
    status,
    headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' }
  });
}

async function checkRateLimit(
  db: D1Database,
  bucket: string,
  maxCount: number,
  windowMs = RATE_WINDOW_MS
): Promise<boolean> {
  const now = Date.now();
  const cutoff = now - windowMs;
  const row = await db
    .prepare(
      `INSERT INTO rate_limits (bucket, count, window_start_ms)
       VALUES (?, 1, ?)
       ON CONFLICT(bucket) DO UPDATE SET
         count = CASE WHEN rate_limits.window_start_ms <= ? THEN 1 ELSE rate_limits.count + 1 END,
         window_start_ms = CASE WHEN rate_limits.window_start_ms <= ? THEN ? ELSE rate_limits.window_start_ms END
       RETURNING count`
    )
    .bind(bucket, now, cutoff, cutoff, now)
    .first<{ count: number }>();

  return (row?.count ?? 1) <= maxCount;
}

export async function upsertEmailUser(db: D1Database, email: string): Promise<UserRow> {
  const now = Date.now();
  const id = crypto.randomUUID();
  await db
    .prepare(
      `INSERT INTO users (id, email, name, google_sub, created_at_ms, updated_at_ms)
       VALUES (?, ?, NULL, NULL, ?, ?)
       ON CONFLICT(email) DO NOTHING`
    )
    .bind(id, email, now, now)
    .run();

  const row = await db
    .prepare('SELECT id, email, name, google_sub FROM users WHERE email = ?')
    .bind(email)
    .first<UserRow>();
  if (!row) {
    throw new Error('Could not load user after sign-in.');
  }
  return row;
}

export async function upsertGoogleUser(
  db: D1Database,
  email: string,
  name: string | null,
  googleSub: string
): Promise<UserRow | { conflict: true }> {
  const now = Date.now();

  const bySub = await db
    .prepare('SELECT id, email, name, google_sub FROM users WHERE google_sub = ?')
    .bind(googleSub)
    .first<UserRow>();
  if (bySub) {
    const nextName = name || bySub.name;
    if (bySub.email !== email || nextName !== bySub.name) {
      const emailOwner = await db
        .prepare('SELECT id FROM users WHERE email = ? AND id != ?')
        .bind(email, bySub.id)
        .first<{ id: string }>();
      let targetEmail = emailOwner ? bySub.email : email;
      try {
        await db
          .prepare('UPDATE users SET email = ?, name = ?, updated_at_ms = ? WHERE id = ?')
          .bind(targetEmail, nextName, now, bySub.id)
          .run();
      } catch {
        targetEmail = bySub.email;
        await db
          .prepare('UPDATE users SET name = ?, updated_at_ms = ? WHERE id = ?')
          .bind(nextName, now, bySub.id)
          .run();
      }
      return { ...bySub, email: targetEmail, name: nextName };
    }
    return bySub;
  }

  const bindGoogleSubAtomically = async (existing: UserRow): Promise<UserRow | { conflict: true }> => {
    if (existing.google_sub && existing.google_sub !== googleSub) {
      return { conflict: true };
    }
    const nextName = name || existing.name;
    const updated = await db
      .prepare(
        `UPDATE users
         SET name = ?, google_sub = COALESCE(google_sub, ?), updated_at_ms = ?
         WHERE id = ? AND (google_sub IS NULL OR google_sub = ?)
         RETURNING id, email, name, google_sub`
      )
      .bind(nextName, googleSub, now, existing.id, googleSub)
      .first<UserRow>();
    if (!updated) {
      return { conflict: true };
    }
    return updated;
  };

  const byEmail = await db
    .prepare('SELECT id, email, name, google_sub FROM users WHERE email = ?')
    .bind(email)
    .first<UserRow>();
  if (byEmail) {
    return bindGoogleSubAtomically(byEmail);
  }

  const id = crypto.randomUUID();
  await db
    .prepare(
      `INSERT INTO users (id, email, name, google_sub, created_at_ms, updated_at_ms)
       VALUES (?, ?, ?, ?, ?, ?)
       ON CONFLICT DO NOTHING`
    )
    .bind(id, email, name, googleSub, now, now)
    .run();

  const created = await db
    .prepare('SELECT id, email, name, google_sub FROM users WHERE google_sub = ? OR email = ?')
    .bind(googleSub, email)
    .first<UserRow>();
  if (!created) {
    throw new Error('Could not create user account.');
  }
  if (!created.google_sub) {
    return bindGoogleSubAtomically(created);
  }
  if (created.google_sub !== googleSub) {
    return { conflict: true };
  }
  return created;
}

async function issueSession(
  env: Env,
  user: UserRow,
  provider: AuthProvider,
  deviceName: string,
  platform: string
): Promise<{
  user: UserProfile;
  accessToken: string;
  accessTokenExpiresAtMs: number;
  refreshToken: string;
  sessionId: string;
  sessionExpiresAtMs: number;
}> {
  const now = Date.now();
  const sessionId = crypto.randomUUID();
  const refreshToken = randomToken(48);
  const tokenHash = await sha256Base64Url(refreshToken);
  const sessionExpiresAtMs = now + SESSION_TTL_MS;

  await env.DB.prepare(
    `INSERT INTO sessions (id, user_id, token_hash, provider, device_name, platform, created_at_ms, last_seen_at_ms, expires_at_ms)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
  )
    .bind(sessionId, user.id, tokenHash, provider, deviceName, platform, now, now, sessionExpiresAtMs)
    .run();

  const signed = await signAccessToken(
    env.JWT_SECRET,
    { sub: user.id, email: user.email, sid: sessionId, prv: provider },
    ACCESS_TOKEN_TTL_SECONDS
  );

  return {
    user: { id: user.id, email: user.email, name: user.name, provider },
    accessToken: signed.token,
    accessTokenExpiresAtMs: signed.expiresAtMs,
    refreshToken,
    sessionId,
    sessionExpiresAtMs
  };
}

export async function authenticateBearer(request: Request, env: Env): Promise<AccessTokenClaims | null> {
  const header = request.headers.get('Authorization');
  if (!header?.startsWith('Bearer ')) {
    return null;
  }
  return verifyAccessToken(env.JWT_SECRET, header.slice(7).trim());
}

export async function authenticateActiveSession(
  request: Request,
  env: Env
): Promise<AuthenticatedSession | null> {
  const claims = await authenticateBearer(request, env);
  if (!claims) {
    return null;
  }
  const now = Date.now();
  const row = await env.DB.prepare(
    'SELECT expires_at_ms FROM sessions WHERE id = ? AND user_id = ? AND expires_at_ms > ?'
  )
    .bind(claims.sid, claims.sub, now)
    .first<{ expires_at_ms: number }>();
  if (!row) {
    return null;
  }
  return { claims, sessionExpiresAtMs: row.expires_at_ms };
}

export async function handleEmailStart(request: Request, env: Env): Promise<Response> {
  const body = (await request.json().catch(() => null)) as { email?: unknown } | null;
  const email = typeof body?.email === 'string' ? normalizeEmail(body.email) : null;
  if (!email) {
    return jsonError('Enter a valid email address.', 400);
  }

  const ipKey = normalizeIpForRateLimit(request.headers.get('CF-Connecting-IP') || '');
  const [emailAllowed, emailDailyAllowed, ipAllowed] = await Promise.all([
    checkRateLimit(env.DB, `otp:start:email:${email}`, 5, RATE_WINDOW_MS),
    checkRateLimit(env.DB, `otp:daily:email:${email}`, 15, DAILY_WINDOW_MS),
    checkRateLimit(env.DB, `otp:start:ip:${ipKey}`, 15, RATE_WINDOW_MS)
  ]);
  if (!emailAllowed || !emailDailyAllowed || !ipAllowed) {
    return jsonError('Too many sign-in codes requested. Please wait a few minutes and try again.', 429);
  }

  const globalDailyAllowed = await checkRateLimit(
    env.DB,
    OTP_GLOBAL_DAILY_BUCKET,
    OTP_GLOBAL_DAILY_LIMIT,
    DAILY_WINDOW_MS
  );
  if (!globalDailyAllowed) {
    return jsonError(
      'Daily email sign-in limit reached. Sign in with Google instead or try again tomorrow.',
      429
    );
  }

  const code = generateSixDigitCode();
  const codeHash = await hmacSha256(env.JWT_SECRET, `${email}:${code}`);
  const now = Date.now();
  const expiresAtMs = now + OTP_TTL_MS;

  await env.DB.prepare(
    `INSERT INTO email_otps (email, code_hash, attempts, created_at_ms, expires_at_ms)
     VALUES (?, ?, 0, ?, ?)
     ON CONFLICT(email) DO UPDATE SET
       code_hash = excluded.code_hash,
       attempts = 0,
       created_at_ms = excluded.created_at_ms,
       expires_at_ms = excluded.expires_at_ms`
  )
    .bind(email, codeHash, now, expiresAtMs)
    .run();

  try {
    const result = await sendOtpEmail(env, email, code);
    return Response.json({
      ok: true,
      expiresInSeconds: Math.floor(OTP_TTL_MS / 1000),
      ...(result.devCode ? { devCode: result.devCode } : {})
    });
  } catch (error) {
    const message = error instanceof Error ? error.message : 'Could not send verification email.';
    return jsonError(message, 503);
  }
}

export async function handleEmailVerify(request: Request, env: Env): Promise<Response> {
  const ipKey = normalizeIpForRateLimit(request.headers.get('CF-Connecting-IP') || '');
  const ipAllowed = await checkRateLimit(env.DB, `otp:verify:ip:${ipKey}`, 30, RATE_WINDOW_MS);
  if (!ipAllowed) {
    return jsonError('Too many verification attempts. Please wait a few minutes and try again.', 429);
  }

  const body = (await request.json().catch(() => null)) as {
    email?: unknown;
    code?: unknown;
    deviceName?: unknown;
    platform?: unknown;
  } | null;

  const email = typeof body?.email === 'string' ? normalizeEmail(body.email) : null;
  const code = typeof body?.code === 'string' ? body.code.replace(/\s+/g, '') : '';
  if (!email || !/^\d{6}$/.test(code)) {
    return jsonError('Enter your email and the 6-digit code.', 400);
  }

  const now = Date.now();
  const claimed = await env.DB.prepare(
    `UPDATE email_otps
     SET attempts = attempts + 1
     WHERE email = ? AND attempts < ? AND expires_at_ms > ?
     RETURNING code_hash, attempts`
  )
    .bind(email, OTP_MAX_ATTEMPTS, now)
    .first<{ code_hash: string; attempts: number }>();

  if (!claimed) {
    return jsonError('That code has expired or reached too many tries. Request a new code.', 400);
  }

  const expectedHash = await hmacSha256(env.JWT_SECRET, `${email}:${code}`);
  if (!constantTimeEqual(claimed.code_hash, expectedHash)) {
    if (claimed.attempts >= OTP_MAX_ATTEMPTS) {
      await env.DB.prepare('DELETE FROM email_otps WHERE email = ?').bind(email).run();
    }
    return jsonError('That 6-digit code does not match. Check your email and try again.', 401);
  }

  const consumed = await env.DB.prepare(
    'DELETE FROM email_otps WHERE email = ? AND code_hash = ? RETURNING email'
  )
    .bind(email, expectedHash)
    .first<{ email: string }>();
  if (!consumed) {
    return jsonError('That code was already used. Request a new code if needed.', 401);
  }

  const user = await upsertEmailUser(env.DB, email);
  const deviceName = sanitizeLabel(body?.deviceName, 'Nida device');
  const platform = sanitizeLabel(body?.platform, 'unknown', 24).toLowerCase();
  const issued = await issueSession(env, user, 'email', deviceName, platform);
  return Response.json(issued);
}

export async function handleGoogleStart(request: Request, env: Env): Promise<Response> {
  if (!env.GOOGLE_CLIENT_ID || !env.GOOGLE_CLIENT_SECRET) {
    return htmlPage(
      'Google Sign-In Unavailable',
      'Google Sign-In is not configured yet',
      'Ask the server owner to add GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET to this Nida sync server, or sign in with your email code instead.',
      503
    );
  }

  const ipKey = normalizeIpForRateLimit(request.headers.get('CF-Connecting-IP') || '');
  const ipAllowed = await checkRateLimit(env.DB, `oauth:start:ip:${ipKey}`, 25, RATE_WINDOW_MS);
  if (!ipAllowed) {
    return htmlPage(
      'Too Many Requests',
      'Please wait a few minutes',
      'Too many Google sign-in attempts from this network. Return to Nida and try again shortly.',
      429
    );
  }

  const url = new URL(request.url);
  const clientRedirectUri = url.searchParams.get('redirect_uri') || '';
  const clientState = url.searchParams.get('state') || '';
  const codeChallenge = url.searchParams.get('code_challenge') || '';
  const deviceName = sanitizeLabel(url.searchParams.get('device_name'), 'Nida device');
  const platform = sanitizeLabel(url.searchParams.get('platform'), 'unknown', 24).toLowerCase();

  if (!isAllowedRedirectUri(clientRedirectUri)) {
    return jsonError('Redirect URI is not allowed.', 400);
  }
  if (clientState.length < 16 || clientState.length > 128 || codeChallenge.length < 32 || codeChallenge.length > 128) {
    return jsonError('Invalid OAuth state or PKCE challenge.', 400);
  }

  const stateId = randomToken(24);
  const expiresAtMs = Date.now() + OAUTH_STATE_TTL_MS;

  await env.DB.prepare(
    `INSERT INTO oauth_states (state_id, client_redirect_uri, client_state, code_challenge, device_name, platform, expires_at_ms)
     VALUES (?, ?, ?, ?, ?, ?, ?)`
  )
    .bind(stateId, clientRedirectUri, clientState, codeChallenge, deviceName, platform, expiresAtMs)
    .run();

  const callbackUri = `${url.origin}/auth/google/callback`;
  const googleUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
  googleUrl.searchParams.set('client_id', env.GOOGLE_CLIENT_ID);
  googleUrl.searchParams.set('redirect_uri', callbackUri);
  googleUrl.searchParams.set('response_type', 'code');
  googleUrl.searchParams.set('scope', 'openid email profile');
  googleUrl.searchParams.set('state', stateId);
  googleUrl.searchParams.set('prompt', 'select_account');

  return Response.redirect(googleUrl.toString(), 302);
}

export async function handleGoogleCallback(request: Request, env: Env): Promise<Response> {
  if (!env.GOOGLE_CLIENT_ID || !env.GOOGLE_CLIENT_SECRET) {
    return htmlPage('Sign-In Error', 'Google Sign-In unavailable', 'Server OAuth credentials are missing.', 503);
  }

  const url = new URL(request.url);
  const oauthError = url.searchParams.get('error');
  const code = url.searchParams.get('code') || '';
  const stateId = url.searchParams.get('state') || '';

  const stored = stateId
    ? await env.DB.prepare(
        `DELETE FROM oauth_states
         WHERE state_id = ? AND expires_at_ms > ?
         RETURNING client_redirect_uri, client_state, code_challenge, device_name, platform`
      )
        .bind(stateId, Date.now())
        .first<{
          client_redirect_uri: string;
          client_state: string;
          code_challenge: string;
          device_name: string;
          platform: string;
        }>()
    : null;

  if (!stored) {
    return htmlPage(
      'Sign-In Expired',
      'This sign-in link expired',
      'Return to Nida and start Google Sign-In again.',
      400
    );
  }

  const redirectWithError = (errorCode: string): Response => {
    const redirect = new URL(stored.client_redirect_uri);
    redirect.searchParams.set('error', errorCode);
    redirect.searchParams.set('state', stored.client_state);
    return Response.redirect(redirect.toString(), 302);
  };

  if (oauthError || !code) {
    return redirectWithError(oauthError || 'cancelled');
  }

  const callbackUri = `${url.origin}/auth/google/callback`;
  const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      code,
      client_id: env.GOOGLE_CLIENT_ID,
      client_secret: env.GOOGLE_CLIENT_SECRET,
      redirect_uri: callbackUri,
      grant_type: 'authorization_code'
    })
  });

  if (!tokenRes.ok) {
    return redirectWithError('google_token_failed');
  }

  const tokenData = (await tokenRes.json().catch(() => null)) as { access_token?: string } | null;
  if (!tokenData?.access_token) {
    return redirectWithError('google_token_failed');
  }

  const profileRes = await fetch('https://openidconnect.googleapis.com/v1/userinfo', {
    headers: { Authorization: `Bearer ${tokenData.access_token}` }
  });
  if (!profileRes.ok) {
    return redirectWithError('google_profile_failed');
  }

  const profile = (await profileRes.json().catch(() => null)) as {
    sub?: string;
    email?: string;
    email_verified?: boolean;
    name?: string;
  } | null;

  const email = profile?.email ? normalizeEmail(profile.email) : null;
  if (!profile?.sub || !email || profile.email_verified !== true) {
    return redirectWithError('email_not_verified');
  }

  const upserted = await upsertGoogleUser(env.DB, email, profile.name?.trim() || null, profile.sub);
  if ('conflict' in upserted) {
    return redirectWithError('account_conflict');
  }

  const exchangeCode = randomToken(32);
  const codeHash = await sha256Base64Url(exchangeCode);
  const expiresAtMs = Date.now() + OAUTH_EXCHANGE_TTL_MS;

  await env.DB.prepare(
    `INSERT INTO oauth_exchanges (code_hash, user_id, code_challenge, device_name, platform, expires_at_ms)
     VALUES (?, ?, ?, ?, ?, ?)`
  )
    .bind(codeHash, upserted.id, stored.code_challenge, stored.device_name, stored.platform, expiresAtMs)
    .run();

  const redirect = new URL(stored.client_redirect_uri);
  redirect.searchParams.set('code', exchangeCode);
  redirect.searchParams.set('state', stored.client_state);
  return Response.redirect(redirect.toString(), 302);
}

export async function handleGoogleExchange(request: Request, env: Env): Promise<Response> {
  const body = (await request.json().catch(() => null)) as {
    code?: unknown;
    codeVerifier?: unknown;
  } | null;

  const code = typeof body?.code === 'string' ? body.code.trim() : '';
  const codeVerifier = typeof body?.codeVerifier === 'string' ? body.codeVerifier.trim() : '';
  if (!code || codeVerifier.length < 43 || codeVerifier.length > 128) {
    return jsonError('Missing or invalid OAuth code or PKCE verifier.', 400);
  }

  const codeHash = await sha256Base64Url(code);
  const computedChallenge = await sha256Base64Url(codeVerifier);

  const row = await env.DB.prepare(
    `DELETE FROM oauth_exchanges
     WHERE code_hash = ? AND code_challenge = ? AND expires_at_ms > ?
     RETURNING user_id, device_name, platform`
  )
    .bind(codeHash, computedChallenge, Date.now())
    .first<{
      user_id: string;
      device_name: string;
      platform: string;
    }>();

  if (!row) {
    return jsonError('Sign-in code expired or verification failed. Try signing in with Google again.', 401);
  }

  const user = await env.DB.prepare('SELECT id, email, name, google_sub FROM users WHERE id = ?')
    .bind(row.user_id)
    .first<UserRow>();
  if (!user) {
    return jsonError('Account not found.', 404);
  }

  const issued = await issueSession(env, user, 'google', row.device_name, row.platform);
  return Response.json(issued);
}

export async function handleRefresh(request: Request, env: Env): Promise<Response> {
  const body = (await request.json().catch(() => null)) as { refreshToken?: unknown } | null;
  const refreshToken = typeof body?.refreshToken === 'string' ? body.refreshToken.trim() : '';
  if (!refreshToken) {
    return jsonError('Missing refresh token.', 400);
  }

  const now = Date.now();
  const incomingHash = await sha256Base64Url(refreshToken);
  const nextRefreshToken = randomToken(48);
  const nextHash = await sha256Base64Url(nextRefreshToken);
  const nextExpiresAtMs = now + SESSION_TTL_MS;

  let session = await env.DB.prepare(
    `UPDATE sessions
     SET token_hash = ?, previous_token_hash = ?, rotated_at_ms = ?, last_seen_at_ms = ?, expires_at_ms = ?
     WHERE token_hash = ? AND expires_at_ms > ?
     RETURNING id, user_id, provider, device_name, platform, expires_at_ms`
  )
    .bind(nextHash, incomingHash, now, now, nextExpiresAtMs, incomingHash, now)
    .first<Omit<SessionRow, 'token_hash' | 'previous_token_hash' | 'rotated_at_ms'>>();

  if (!session) {
    const graceCutoff = now - REFRESH_GRACE_MS;
    session = await env.DB.prepare(
      `UPDATE sessions
       SET token_hash = ?, previous_token_hash = NULL, rotated_at_ms = ?, last_seen_at_ms = ?, expires_at_ms = ?
       WHERE previous_token_hash = ? AND rotated_at_ms >= ? AND expires_at_ms > ?
       RETURNING id, user_id, provider, device_name, platform, expires_at_ms`
    )
      .bind(nextHash, now, now, nextExpiresAtMs, incomingHash, graceCutoff, now)
      .first<Omit<SessionRow, 'token_hash' | 'previous_token_hash' | 'rotated_at_ms'>>();
  }

  if (!session) {
    return jsonError('Session expired. Please sign in again.', 401);
  }

  const user = await env.DB.prepare('SELECT id, email, name, google_sub FROM users WHERE id = ?')
    .bind(session.user_id)
    .first<UserRow>();
  if (!user) {
    return jsonError('Account not found.', 401);
  }

  const provider: AuthProvider = session.provider === 'google' ? 'google' : 'email';
  const signed = await signAccessToken(
    env.JWT_SECRET,
    { sub: user.id, email: user.email, sid: session.id, prv: provider },
    ACCESS_TOKEN_TTL_SECONDS
  );

  return Response.json({
    user: { id: user.id, email: user.email, name: user.name, provider },
    accessToken: signed.token,
    accessTokenExpiresAtMs: signed.expiresAtMs,
    refreshToken: nextRefreshToken,
    sessionId: session.id,
    sessionExpiresAtMs: nextExpiresAtMs
  });
}

export async function handleLogout(request: Request, env: Env): Promise<Response> {
  const body = (await request.json().catch(() => null)) as { refreshToken?: unknown } | null;
  const refreshToken = typeof body?.refreshToken === 'string' ? body.refreshToken.trim() : '';

  let revoked: { id: string; user_id: string } | null = null;
  if (refreshToken) {
    const hash = await sha256Base64Url(refreshToken);
    revoked = await env.DB.prepare(
      'DELETE FROM sessions WHERE token_hash = ? OR previous_token_hash = ? RETURNING id, user_id'
    )
      .bind(hash, hash)
      .first<{ id: string; user_id: string }>();
  }

  const claims = await authenticateBearer(request, env);
  if (claims) {
    const byJwt = await env.DB.prepare(
      'DELETE FROM sessions WHERE id = ? AND user_id = ? RETURNING id, user_id'
    )
      .bind(claims.sid, claims.sub)
      .first<{ id: string; user_id: string }>();
    if (!revoked) {
      revoked = byJwt ?? { id: claims.sid, user_id: claims.sub };
    }
  }

  if (revoked) {
    const stub = env.USER_SYNC.get(env.USER_SYNC.idFromName(revoked.user_id));
    await stub.fetch(`https://sync.internal/revoke-session?sessionId=${encodeURIComponent(revoked.id)}`, {
      method: 'POST'
    });
  }

  return Response.json({ ok: true });
}

export async function handleMe(request: Request, env: Env): Promise<Response> {
  const active = await authenticateActiveSession(request, env);
  if (!active) {
    return jsonError('Unauthorized', 401);
  }
  const { claims } = active;
  const user = await env.DB.prepare('SELECT id, email, name, google_sub FROM users WHERE id = ?')
    .bind(claims.sub)
    .first<UserRow>();
  if (!user) {
    return jsonError('Account not found.', 401);
  }

  const rows = await env.DB.prepare(
    `SELECT id, device_name, platform, provider, last_seen_at_ms
     FROM sessions WHERE user_id = ? AND expires_at_ms > ?
     ORDER BY last_seen_at_ms DESC`
  )
    .bind(user.id, Date.now())
    .all<{
      id: string;
      device_name: string;
      platform: string;
      provider: string;
      last_seen_at_ms: number;
    }>();

  const sessions: SessionInfo[] = (rows.results || []).map((row) => ({
    id: row.id,
    deviceName: row.device_name,
    platform: row.platform,
    provider: row.provider === 'google' ? 'google' : 'email',
    lastSeenAtMs: row.last_seen_at_ms,
    current: row.id === claims.sid
  }));

  return Response.json({
    user: { id: user.id, email: user.email, name: user.name, provider: claims.prv },
    sessions
  });
}

export async function handleDeleteAccount(request: Request, env: Env): Promise<Response> {
  const active = await authenticateActiveSession(request, env);
  if (!active) {
    return jsonError('Unauthorized', 401);
  }
  const { claims } = active;

  const stub = env.USER_SYNC.get(env.USER_SYNC.idFromName(claims.sub));
  const purgeRes = await stub.fetch('https://sync.internal/purge', { method: 'DELETE' });
  if (!purgeRes.ok) {
    return jsonError('Could not erase synced cloud data right now. Please try again.', 502);
  }

  await env.DB.batch([
    env.DB.prepare('DELETE FROM sessions WHERE user_id = ?').bind(claims.sub),
    env.DB.prepare('DELETE FROM users WHERE id = ?').bind(claims.sub)
  ]);

  return Response.json({ ok: true });
}

export async function cleanupExpiredRows(db: D1Database): Promise<void> {
  const now = Date.now();
  const rateCutoff = now - DAILY_WINDOW_MS;
  await db.batch([
    db.prepare('DELETE FROM sessions WHERE expires_at_ms <= ?').bind(now),
    db.prepare('DELETE FROM email_otps WHERE expires_at_ms <= ?').bind(now),
    db.prepare('DELETE FROM oauth_states WHERE expires_at_ms <= ?').bind(now),
    db.prepare('DELETE FROM oauth_exchanges WHERE expires_at_ms <= ?').bind(now),
    db.prepare('DELETE FROM rate_limits WHERE window_start_ms <= ?').bind(rateCutoff)
  ]);
}
