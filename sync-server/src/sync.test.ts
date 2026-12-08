import { describe, expect, it, vi } from 'vitest';

vi.mock('./sync-do', () => ({
  UserSyncDO: class {}
}));

import { FAVICON_PNG, OG_IMAGE_PNG, pngResponse } from './assets';
import {
  OTP_GLOBAL_DAILY_BUCKET,
  OTP_GLOBAL_DAILY_LIMIT,
  handleEmailStart,
  isAllowedRedirectUri,
  normalizeEmail,
  normalizeIpForRateLimit,
  upsertEmailUser,
  upsertGoogleUser
} from './auth';
import worker, { withSecurityHeaders } from './index';
import { renderHomePage, renderPrivacyPage, renderRobotsTxt, renderSitemapXml } from './pages';
import type { Env } from './types';
import {
  generateSixDigitCode,
  sha256Base64Url,
  signAccessToken,
  verifyAccessToken,
  verifyPkceS256
} from './crypto';
import {
  MAX_FUTURE_SKEW_MS,
  clampTimestamp,
  isValidIsoDate,
  sanitizePrefEntries,
  sanitizeTrackerItem
} from './validate';

describe('nida-sync crypto and validation', () => {
  it('signs and verifies access JWTs and rejects tampering or expiry', async () => {
    const secret = 'test-secret-key-32-bytes-minimum-value';
    const { token } = await signAccessToken(
      secret,
      { sub: 'user-1', email: 'ahmad@example.com', sid: 'sess-1', prv: 'email' },
      60
    );
    const claims = await verifyAccessToken(secret, token);
    expect(claims?.sub).toBe('user-1');
    expect(claims?.email).toBe('ahmad@example.com');
    expect(claims?.prv).toBe('email');

    expect(await verifyAccessToken('wrong-secret', token)).toBeNull();
    expect(await verifyAccessToken(secret, `${token}x`)).toBeNull();

    const expired = await signAccessToken(
      secret,
      { sub: 'user-1', email: 'ahmad@example.com', sid: 'sess-1', prv: 'google' },
      -10
    );
    expect(await verifyAccessToken(secret, expired.token)).toBeNull();
  });

  it('verifies PKCE S256 challenges', async () => {
    const verifier = 'a'.repeat(48);
    const challenge = await sha256Base64Url(verifier);
    expect(await verifyPkceS256(verifier, challenge)).toBe(true);
    expect(await verifyPkceS256('b'.repeat(48), challenge)).toBe(false);
    expect(await verifyPkceS256('too-short', challenge)).toBe(false);
  });

  it('generates 6-digit numeric OTP codes', () => {
    for (let i = 0; i < 20; i += 1) {
      expect(generateSixDigitCode()).toMatch(/^\d{6}$/);
    }
  });

  it('strictly allowlists desktop loopback and mobile deep-link OAuth redirects', () => {
    expect(isAllowedRedirectUri('nida://auth/callback')).toBe(true);
    expect(isAllowedRedirectUri('http://127.0.0.1:43210/callback')).toBe(true);
    expect(isAllowedRedirectUri('http://localhost:51234/callback')).toBe(true);

    expect(isAllowedRedirectUri('https://evil.example.com/callback')).toBe(false);
    expect(isAllowedRedirectUri('http://127.0.0.1:80/callback')).toBe(false);
    expect(isAllowedRedirectUri('http://127.0.0.1:43210/other')).toBe(false);
    expect(isAllowedRedirectUri('javascript:alert(1)')).toBe(false);
    expect(isAllowedRedirectUri('nida://other')).toBe(false);
  });

  it('normalizes valid emails and IPv6 /64 prefixes', () => {
    expect(normalizeEmail('  Ahmad@Example.COM  ')).toBe('ahmad@example.com');
    expect(normalizeEmail('not-an-email')).toBeNull();
    expect(normalizeEmail('')).toBeNull();

    expect(normalizeIpForRateLimit('2001:db8:abcd:12::1')).toBe(
      normalizeIpForRateLimit('2001:db8:abcd:12::ffff')
    );
    expect(normalizeIpForRateLimit('203.0.113.5')).toBe('v4:203.0.113.5');
  });

  it('validates real calendar dates and clamps future-skewed timestamps', () => {
    expect(isValidIsoDate('2024-02-29')).toBe(true);
    expect(isValidIsoDate('2026-02-29')).toBe(false);
    expect(isValidIsoDate('2026-02-30')).toBe(false);
    expect(isValidIsoDate('1999-12-31')).toBe(false);
    expect(isValidIsoDate('2026-13-01')).toBe(false);

    const now = 1_700_000_000_000;
    expect(clampTimestamp(now + 60_000, now)).toBe(now + 60_000);
    expect(clampTimestamp(now + 99_999_999, now)).toBe(now + MAX_FUTURE_SKEW_MS);
  });

  it('sanitizes tracker marks including null tombstones and rejects sunrise or bad dates', () => {
    const now = 1_700_000_000_000;
    expect(
      sanitizeTrackerItem(
        { dateIso: '2026-12-07', prayerId: 'fajr', status: 'on_time', updatedAtMs: now },
        now
      )
    ).toEqual({ dateIso: '2026-12-07', prayerId: 'fajr', status: 'on_time', updatedAtMs: now });

    expect(
      sanitizeTrackerItem(
        { dateIso: '2026-12-07', prayerId: 'isha', status: null, updatedAtMs: now + 1 },
        now
      )
    ).toEqual({ dateIso: '2026-12-07', prayerId: 'isha', status: null, updatedAtMs: now + 1 });

    expect(
      sanitizeTrackerItem(
        { dateIso: '2026-12-07', prayerId: 'sunrise', status: 'on_time', updatedAtMs: now },
        now
      )
    ).toBeNull();

    expect(
      sanitizeTrackerItem(
        { dateIso: '2026-02-30', prayerId: 'fajr', status: 'late', updatedAtMs: now },
        now
      )
    ).toBeNull();
  });

  it('accepts valid preference sections and ignores unknown ones', () => {
    const now = 1_700_000_000_000;
    const entries = sanitizePrefEntries(
      {
        display: { value: { theme: 'dark', timeFormat: '24h', showArabicNames: true }, updatedAtMs: 500 },
        unknownSection: { value: { foo: 1 }, updatedAtMs: 500 }
      },
      now
    );
    expect(entries).toHaveLength(1);
    expect(entries[0][0]).toBe('display');
    expect(entries[0][1].updatedAtMs).toBe(500);
  });

  it('serves valid PNG bytes for favicon and social preview assets', async () => {
    const pngSignature = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
    expect(Array.from(FAVICON_PNG.slice(0, 8))).toEqual(pngSignature);
    expect(Array.from(OG_IMAGE_PNG.slice(0, 8))).toEqual(pngSignature);

    const res = pngResponse(OG_IMAGE_PNG);
    expect(res.status).toBe(200);
    expect(res.headers.get('Content-Type')).toBe('image/png');
    expect(res.headers.get('Cache-Control')).toBe('public, max-age=86400');
    expect((await res.arrayBuffer()).byteLength).toBe(OG_IMAGE_PNG.byteLength);
  });

  it('renders public pages with SEO metadata, Open Graph, Twitter cards, JSON-LD, robots.txt, and sitemap.xml', async () => {
    const homeHtml = await renderHomePage().text();
    expect(homeHtml).toContain('<link rel="canonical" href="https://nida-sync.buhmeed.com/" />');
    expect(homeHtml).toContain('<link rel="icon" type="image/png" href="/favicon.png" />');
    expect(homeHtml).toContain('<link rel="apple-touch-icon" href="/apple-touch-icon.png" />');
    expect(homeHtml).toContain('<meta name="theme-color" content="#111110" />');
    expect(homeHtml).toContain('<meta name="robots" content="index, follow" />');
    expect(homeHtml).toContain('property="og:image" content="https://nida-sync.buhmeed.com/og-image.png"');
    expect(homeHtml).toContain('name="twitter:card" content="summary"');
    expect(homeHtml).toContain('"@type":"SoftwareApplication"');
    expect(homeHtml).toContain('<img class="brand-logo" src="/favicon.png"');

    const privacyHtml = await renderPrivacyPage().text();
    expect(privacyHtml).toContain('<link rel="canonical" href="https://nida-sync.buhmeed.com/privacy" />');
    expect(privacyHtml).toContain('property="og:url" content="https://nida-sync.buhmeed.com/privacy"');
    expect(privacyHtml).not.toContain('application/ld+json');

    const robotsRes = renderRobotsTxt();
    expect(robotsRes.headers.get('Content-Type')).toContain('text/plain');
    const robots = await robotsRes.text();
    expect(robots).toContain('Allow: /privacy');
    expect(robots).toContain('Disallow: /auth/');
    expect(robots).toContain('Disallow: /sync/');
    expect(robots).toContain('Sitemap: https://nida-sync.buhmeed.com/sitemap.xml');

    const sitemapRes = renderSitemapXml();
    expect(sitemapRes.headers.get('Content-Type')).toContain('application/xml');
    const sitemap = await sitemapRes.text();
    expect(sitemap).toContain('<loc>https://nida-sync.buhmeed.com/</loc>');
    expect(sitemap).toContain('<loc>https://nida-sync.buhmeed.com/privacy</loc>');
  });

  it('merges Google and email OTP sign-ins for the same email into one account and blocks conflicting Google subs', async () => {
    type Row = { id: string; email: string; name: string | null; google_sub: string | null };
    const users: Row[] = [];

    const mockDb = {
      prepare(sql: string) {
        return {
          bind(...args: unknown[]) {
            return {
              async run() {
                if (sql.includes('INSERT INTO users')) {
                  const [id, email, ...rest] = args as [string, string, ...unknown[]];
                  const isGoogleInsert = !sql.includes('NULL, NULL');
                  const googleSub = isGoogleInsert ? (rest[1] as string | null) : null;
                  const conflict = users.some(
                    (u) => u.email === email || (googleSub !== null && u.google_sub === googleSub)
                  );
                  if (!conflict) {
                    users.push({
                      id,
                      email,
                      name: isGoogleInsert ? (rest[0] as string | null) : null,
                      google_sub: googleSub
                    });
                  }
                } else if (sql.includes('UPDATE users SET email = ?, name = ?')) {
                  const [email, name, , id] = args as [string, string | null, number, string];
                  if (users.some((u) => u.email === email && u.id !== id)) {
                    throw new Error('UNIQUE constraint failed: users.email');
                  }
                  const row = users.find((u) => u.id === id);
                  if (row) {
                    row.email = email;
                    row.name = name;
                  }
                } else if (sql.includes('UPDATE users SET name = ?, updated_at_ms = ?')) {
                  const [name, , id] = args as [string | null, number, string];
                  const row = users.find((u) => u.id === id);
                  if (row) {
                    row.name = name;
                  }
                }
                return { success: true };
              },
              async first<T>() {
                if (sql.includes('WHERE id = ? AND (google_sub IS NULL OR google_sub = ?)')) {
                  const [name, googleSub, , id, expectedSub] = args as [string | null, string, number, string, string];
                  const row = users.find(
                    (u) => u.id === id && (u.google_sub === null || u.google_sub === expectedSub)
                  );
                  if (!row) {
                    return null;
                  }
                  row.name = name;
                  row.google_sub = row.google_sub ?? googleSub;
                  return { ...row } as T;
                }
                if (sql.includes('WHERE google_sub = ? OR email = ?')) {
                  const [sub, email] = args as [string, string];
                  const row = users.find((u) => u.google_sub === sub || u.email === email);
                  return (row ? { ...row } : null) as T | null;
                }
                if (sql.includes('WHERE google_sub = ?')) {
                  const [sub] = args as [string];
                  const row = users.find((u) => u.google_sub === sub);
                  return (row ? { ...row } : null) as T | null;
                }
                if (sql.includes('WHERE email = ? AND id != ?')) {
                  const [email, id] = args as [string, string];
                  const row = users.find((u) => u.email === email && u.id !== id);
                  return (row ? { ...row } : null) as T | null;
                }
                if (sql.includes('WHERE email = ?')) {
                  const [email] = args as [string];
                  const row = users.find((u) => u.email === email);
                  return (row ? { ...row } : null) as T | null;
                }
                return null;
              }
            };
          }
        };
      }
    } as unknown as D1Database;

    const googleUser = await upsertGoogleUser(mockDb, 'ahmad@example.com', 'Ahmad', 'google-sub-1');
    expect('conflict' in googleUser).toBe(false);
    if ('conflict' in googleUser) throw new Error('unexpected conflict');
    const emailUser = await upsertEmailUser(mockDb, 'ahmad@example.com');
    expect(emailUser.id).toBe(googleUser.id);
    expect(emailUser.google_sub).toBe('google-sub-1');
    expect(emailUser.name).toBe('Ahmad');

    const emailFirst = await upsertEmailUser(mockDb, 'salma@example.com');
    const googleSecond = await upsertGoogleUser(mockDb, 'salma@example.com', 'Salma', 'google-sub-2');
    expect('conflict' in googleSecond).toBe(false);
    if ('conflict' in googleSecond) throw new Error('unexpected conflict');
    expect(googleSecond.id).toBe(emailFirst.id);
    expect(googleSecond.google_sub).toBe('google-sub-2');

    const conflict = await upsertGoogleUser(mockDb, 'ahmad@example.com', 'Other', 'google-sub-evil');
    expect(conflict).toEqual({ conflict: true });

    const updated = await upsertGoogleUser(mockDb, 'salma@example.com', 'Ahmad Updated', 'google-sub-1');
    expect('conflict' in updated).toBe(false);
    if ('conflict' in updated) throw new Error('unexpected conflict');
    expect(updated.id).toBe(googleUser.id);
    expect(updated.email).toBe('ahmad@example.com');
    expect(updated.name).toBe('Ahmad Updated');
  });

  it('enforces the global daily OTP cap and returns 429 cleanly', async () => {
    const now = Date.now();
    const rateLimits = new Map<string, { count: number; windowStartMs: number }>([
      [OTP_GLOBAL_DAILY_BUCKET, { count: OTP_GLOBAL_DAILY_LIMIT - 1, windowStartMs: now }]
    ]);
    let otpInserts = 0;

    const mockDb = {
      prepare(sql: string) {
        return {
          bind(...args: unknown[]) {
            return {
              async first<T>() {
                if (sql.includes('INSERT INTO rate_limits')) {
                  const [bucket, ts, cutoff] = args as [string, number, number];
                  const existing = rateLimits.get(bucket);
                  if (!existing || existing.windowStartMs <= cutoff) {
                    rateLimits.set(bucket, { count: 1, windowStartMs: ts });
                    return { count: 1 } as T;
                  }
                  existing.count += 1;
                  return { count: existing.count } as T;
                }
                return null;
              },
              async run() {
                if (sql.includes('INSERT INTO email_otps')) {
                  otpInserts += 1;
                }
                return { success: true };
              }
            };
          }
        };
      }
    } as unknown as D1Database;

    const env: Env = {
      DB: mockDb,
      USER_SYNC: {} as DurableObjectNamespace,
      JWT_SECRET: 'test-secret-key-32-bytes-minimum-value',
      DEV_MODE: 'true'
    };

    const allowedRes = await handleEmailStart(
      new Request('https://nida-sync.buhmeed.com/auth/email/start', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '198.51.100.10' },
        body: JSON.stringify({ email: 'first@example.com' })
      }),
      env
    );
    expect(allowedRes.status).toBe(200);
    expect(otpInserts).toBe(1);

    const cappedRes = await handleEmailStart(
      new Request('https://nida-sync.buhmeed.com/auth/email/start', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '198.51.100.11' },
        body: JSON.stringify({ email: 'second@example.com' })
      }),
      env
    );
    expect(cappedRes.status).toBe(429);
    const cappedBody = (await cappedRes.json()) as { error?: string };
    expect(cappedBody.error).toBe(
      'Daily email sign-in limit reached. Sign in with Google instead or try again tomorrow.'
    );
    expect(otpInserts).toBe(1);
    expect(rateLimits.get(OTP_GLOBAL_DAILY_BUCKET)?.count).toBe(OTP_GLOBAL_DAILY_LIMIT + 1);
  });

  it('applies security headers to HTTP responses and skips 101 WebSocket upgrades', async () => {
    const jsonRes = withSecurityHeaders(Response.json({ ok: true }, { status: 200 }));
    expect(jsonRes.status).toBe(200);
    expect(jsonRes.headers.get('X-Content-Type-Options')).toBe('nosniff');
    expect(jsonRes.headers.get('Referrer-Policy')).toBe('no-referrer');
    expect(jsonRes.headers.get('X-Frame-Options')).toBe('DENY');
    expect(await jsonRes.json()).toEqual({ ok: true });

    const redirectRes = withSecurityHeaders(Response.redirect('https://nida-sync.buhmeed.com/privacy', 302));
    expect(redirectRes.status).toBe(302);
    expect(redirectRes.headers.get('Location')).toBe('https://nida-sync.buhmeed.com/privacy');
    expect(redirectRes.headers.get('X-Content-Type-Options')).toBe('nosniff');
    expect(redirectRes.headers.get('Referrer-Policy')).toBe('no-referrer');
    expect(redirectRes.headers.get('X-Frame-Options')).toBe('DENY');

    const healthRes = await worker.fetch(
      new Request('https://nida-sync.buhmeed.com/health', { method: 'GET' }),
      {
        DB: {} as D1Database,
        USER_SYNC: {} as DurableObjectNamespace,
        JWT_SECRET: 'test-secret-key-32-bytes-minimum-value'
      }
    );
    expect(healthRes.status).toBe(200);
    expect(healthRes.headers.get('X-Content-Type-Options')).toBe('nosniff');
    expect(healthRes.headers.get('Referrer-Policy')).toBe('no-referrer');
    expect(healthRes.headers.get('X-Frame-Options')).toBe('DENY');

    const wsUpgrade = {
      status: 101,
      headers: new Headers()
    } as unknown as Response;
    const preserved = withSecurityHeaders(wsUpgrade);
    expect(preserved).toBe(wsUpgrade);
    expect(preserved.headers.get('X-Content-Type-Options')).toBeNull();
    expect(preserved.headers.get('Referrer-Policy')).toBeNull();
    expect(preserved.headers.get('X-Frame-Options')).toBeNull();
  });

  it('redirects /install.ps1 to the GitHub raw Windows installer script', async () => {
    const res = await worker.fetch(
      new Request('https://nida-sync.buhmeed.com/install.ps1', { method: 'GET' }),
      {
        DB: {} as D1Database,
        USER_SYNC: {} as DurableObjectNamespace,
        JWT_SECRET: ''
      }
    );
    expect(res.status).toBe(302);
    expect(res.headers.get('Location')).toBe(
      'https://raw.githubusercontent.com/Ahmadelmacho/nida/main/install.ps1'
    );
    expect(res.headers.get('X-Content-Type-Options')).toBe('nosniff');
  });
});
