import { FAVICON_PNG, OG_IMAGE_PNG, pngResponse } from './assets';
import {
  authenticateActiveSession,
  cleanupExpiredRows,
  handleDeleteAccount,
  handleEmailStart,
  handleEmailVerify,
  handleGoogleCallback,
  handleGoogleExchange,
  handleGoogleStart,
  handleLogout,
  handleMe,
  handleRefresh
} from './auth';
import { renderHomePage, renderPrivacyPage, renderRobotsTxt, renderSitemapXml } from './pages';
import { UserSyncDO } from './sync-do';
import type { Env } from './types';

export { UserSyncDO };

export function withSecurityHeaders(response: Response): Response {
  if (response.status === 101) {
    return response;
  }
  const headers = new Headers(response.headers);
  headers.set('X-Content-Type-Options', 'nosniff');
  headers.set('Referrer-Policy', 'no-referrer');
  headers.set('X-Frame-Options', 'DENY');
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers
  });
}

async function handleRequest(request: Request, env: Env): Promise<Response> {
  const url = new URL(request.url);
  const { pathname } = url;
  const isReadMethod = request.method === 'GET' || request.method === 'HEAD';

  if (isReadMethod) {
    if (pathname === '/' || pathname === '') {
      return renderHomePage();
    }
    if (pathname === '/privacy' || pathname === '/privacy/') {
      return renderPrivacyPage();
    }
    if (pathname === '/favicon.ico' || pathname === '/favicon.png') {
      return pngResponse(FAVICON_PNG);
    }
    if (pathname === '/apple-touch-icon.png' || pathname === '/og-image.png') {
      return pngResponse(OG_IMAGE_PNG);
    }
    if (pathname === '/robots.txt') {
      return renderRobotsTxt();
    }
    if (pathname === '/sitemap.xml') {
      return renderSitemapXml();
    }
    if (pathname === '/install.ps1') {
      return Response.redirect(
        'https://raw.githubusercontent.com/Ahmadelmacho/nida/main/install.ps1',
        302
      );
    }
  }

  if (pathname === '/health' && request.method === 'GET') {
    return Response.json({
      ok: true,
      service: 'nida-sync',
      googleEnabled: Boolean(env.GOOGLE_CLIENT_ID && env.GOOGLE_CLIENT_SECRET),
      emailEnabled: Boolean(env.RESEND_API_KEY || env.BREVO_API_KEY || env.DEV_MODE === 'true')
    });
  }

  if (!env.JWT_SECRET) {
    return Response.json({ error: 'Server JWT_SECRET is not configured.' }, { status: 500 });
  }

  if (pathname === '/auth/email/start' && request.method === 'POST') {
    return await handleEmailStart(request, env);
  }
  if (pathname === '/auth/email/verify' && request.method === 'POST') {
    return await handleEmailVerify(request, env);
  }
  if (pathname === '/auth/google/start' && request.method === 'GET') {
    return await handleGoogleStart(request, env);
  }
  if (pathname === '/auth/google/callback' && request.method === 'GET') {
    return await handleGoogleCallback(request, env);
  }
  if (pathname === '/auth/google/exchange' && request.method === 'POST') {
    return await handleGoogleExchange(request, env);
  }
  if (pathname === '/auth/refresh' && request.method === 'POST') {
    return await handleRefresh(request, env);
  }
  if (pathname === '/auth/logout' && request.method === 'POST') {
    return await handleLogout(request, env);
  }
  if (pathname === '/auth/me' && request.method === 'GET') {
    return await handleMe(request, env);
  }
  if (pathname === '/auth/account' && request.method === 'DELETE') {
    return await handleDeleteAccount(request, env);
  }

  if (pathname === '/sync/ws' || pathname === '/sync/snapshot' || pathname === '/sync/push') {
    const active = await authenticateActiveSession(request, env);
    if (!active) {
      return Response.json({ error: 'Unauthorized' }, { status: 401 });
    }
    const stub = env.USER_SYNC.get(env.USER_SYNC.idFromName(active.claims.sub));
    const internalPath = pathname.slice('/sync'.length);
    const internalUrl = new URL(`https://sync.internal${internalPath}${url.search}`);

    if (pathname === '/sync/ws') {
      const headers = new Headers(request.headers);
      headers.set('X-Nida-Session-Id', active.claims.sid);
      headers.set('X-Nida-Session-Expires-Ms', String(active.sessionExpiresAtMs));
      return stub.fetch(new Request(internalUrl.toString(), { method: 'GET', headers }));
    }

    const forwardHeaders = new Headers({
      'Content-Type': request.headers.get('Content-Type') || 'application/json'
    });
    const contentLength = request.headers.get('Content-Length');
    if (contentLength) {
      forwardHeaders.set('Content-Length', contentLength);
    }

    return stub.fetch(
      new Request(internalUrl.toString(), {
        method: request.method,
        headers: forwardHeaders,
        body: request.method === 'GET' || request.method === 'HEAD' ? undefined : request.body
      })
    );
  }

  return Response.json({ error: 'Not found' }, { status: 404 });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    try {
      const response = await handleRequest(request, env);
      return withSecurityHeaders(response);
    } catch (error) {
      console.error('Unhandled nida-sync error:', error);
      return withSecurityHeaders(Response.json({ error: 'Internal server error.' }, { status: 500 }));
    }
  },

  async scheduled(_controller: ScheduledController, env: Env): Promise<void> {
    await cleanupExpiredRows(env.DB);
  }
};
