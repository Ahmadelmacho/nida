import { DurableObject } from 'cloudflare:workers';
import {
  VALID_PREF_SECTIONS,
  type Env,
  type PrefSection,
  type PrefSyncMap,
  type PrayerId,
  type PrayerMark,
  type SyncPushPayload,
  type TrackerSyncItem
} from './types';
import { MAX_BATCH_TRACKER, sanitizePrefEntries, sanitizeTrackerItem } from './validate';

export const MAX_WS_MESSAGE_CHARS = 128 * 1024;
export const MAX_HTTP_PUSH_BYTES = 256 * 1024;

interface WsAttachment {
  clientId: string;
  sessionId: string;
  expiresAtMs: number;
}

interface WsClientMessage {
  type: string;
  sinceRev?: number;
  tracker?: TrackerSyncItem[];
  prefs?: PrefSyncMap;
  requestId?: string;
}

export interface SyncSnapshotWithRev {
  rev: number;
  serverTimeMs: number;
  tracker: TrackerSyncItem[];
  prefs: PrefSyncMap;
}

interface PushResult {
  rev: number;
  serverTimeMs: number;
  acceptedTracker: TrackerSyncItem[];
  acceptedPrefs: PrefSyncMap;
  conflicts: {
    tracker: TrackerSyncItem[];
    prefs: PrefSyncMap;
  };
}

export class UserSyncDO extends DurableObject<Env> {
  private initialized = false;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  private ensureSchema(): void {
    if (this.initialized) {
      return;
    }
    const sql = this.ctx.storage.sql;
    sql.exec(`
      CREATE TABLE IF NOT EXISTS sync_meta (
        key TEXT PRIMARY KEY,
        val INTEGER NOT NULL
      ) WITHOUT ROWID;
    `);
    sql.exec(`
      CREATE TABLE IF NOT EXISTS tracker_marks (
        date_iso TEXT NOT NULL,
        prayer_id TEXT NOT NULL,
        status TEXT,
        updated_at_ms INTEGER NOT NULL,
        rev INTEGER NOT NULL DEFAULT 1,
        PRIMARY KEY (date_iso, prayer_id)
      ) WITHOUT ROWID;
    `);
    sql.exec(`
      CREATE TABLE IF NOT EXISTS pref_sections (
        section TEXT PRIMARY KEY,
        value_json TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        rev INTEGER NOT NULL DEFAULT 1
      ) WITHOUT ROWID;
    `);

    const trackerCols = sql.exec<{ name: string }>('PRAGMA table_info(tracker_marks)').toArray();
    if (!trackerCols.some((c) => c.name === 'rev')) {
      sql.exec('ALTER TABLE tracker_marks ADD COLUMN rev INTEGER NOT NULL DEFAULT 1');
    }
    const prefCols = sql.exec<{ name: string }>('PRAGMA table_info(pref_sections)').toArray();
    if (!prefCols.some((c) => c.name === 'rev')) {
      sql.exec('ALTER TABLE pref_sections ADD COLUMN rev INTEGER NOT NULL DEFAULT 1');
    }

    sql.exec('CREATE INDEX IF NOT EXISTS idx_tracker_rev ON tracker_marks(rev)');
    sql.exec('CREATE INDEX IF NOT EXISTS idx_prefs_rev ON pref_sections(rev)');
    this.initialized = true;
  }

  private currentRev(): number {
    this.ensureSchema();
    const row = this.ctx.storage.sql
      .exec<{ val: number }>("SELECT val FROM sync_meta WHERE key = 'rev'")
      .toArray()[0];
    if (row) {
      return row.val;
    }
    const maxTracker =
      this.ctx.storage.sql.exec<{ m: number | null }>('SELECT MAX(rev) AS m FROM tracker_marks').toArray()[0]?.m ?? 0;
    const maxPrefs =
      this.ctx.storage.sql.exec<{ m: number | null }>('SELECT MAX(rev) AS m FROM pref_sections').toArray()[0]?.m ?? 0;
    return Math.max(maxTracker, maxPrefs);
  }

  private setRev(nextRev: number): void {
    this.ctx.storage.sql.exec(
      `INSERT INTO sync_meta (key, val) VALUES ('rev', ?)
       ON CONFLICT(key) DO UPDATE SET val = excluded.val`,
      nextRev
    );
  }

  private readSnapshot(sinceRev: number): SyncSnapshotWithRev {
    this.ensureSchema();
    const sql = this.ctx.storage.sql;
    const rev = this.currentRev();

    const trackerRows = sql
      .exec<{ date_iso: string; prayer_id: string; status: string | null; updated_at_ms: number }>(
        sinceRev > 0
          ? 'SELECT date_iso, prayer_id, status, updated_at_ms FROM tracker_marks WHERE rev > ?'
          : 'SELECT date_iso, prayer_id, status, updated_at_ms FROM tracker_marks',
        ...(sinceRev > 0 ? [sinceRev] : [])
      )
      .toArray();

    const prefRows = sql
      .exec<{ section: string; value_json: string; updated_at_ms: number }>(
        sinceRev > 0
          ? 'SELECT section, value_json, updated_at_ms FROM pref_sections WHERE rev > ?'
          : 'SELECT section, value_json, updated_at_ms FROM pref_sections',
        ...(sinceRev > 0 ? [sinceRev] : [])
      )
      .toArray();

    const tracker: TrackerSyncItem[] = trackerRows.map((row) => ({
      dateIso: row.date_iso,
      prayerId: row.prayer_id as PrayerId,
      status: (row.status as PrayerMark | null) ?? null,
      updatedAtMs: row.updated_at_ms
    }));

    const prefs: PrefSyncMap = {};
    for (const row of prefRows) {
      if (VALID_PREF_SECTIONS.has(row.section)) {
        try {
          prefs[row.section as PrefSection] = {
            value: JSON.parse(row.value_json),
            updatedAtMs: row.updated_at_ms
          };
        } catch {
        }
      }
    }

    return { rev, serverTimeMs: Date.now(), tracker, prefs };
  }

  private applyPush(payload: SyncPushPayload, originClientId: string): PushResult {
    this.ensureSchema();
    const sql = this.ctx.storage.sql;
    const nowMs = Date.now();
    const acceptedTracker: TrackerSyncItem[] = [];
    const acceptedPrefs: PrefSyncMap = {};
    const conflictTracker: TrackerSyncItem[] = [];
    const conflictPrefs: PrefSyncMap = {};

    let rev = this.currentRev();
    let bumped = false;
    const nextRev = (): number => {
      if (!bumped) {
        rev += 1;
        bumped = true;
      }
      return rev;
    };

    const rawTracker = Array.isArray(payload.tracker) ? payload.tracker : [];
    for (const rawItem of rawTracker) {
      const item = sanitizeTrackerItem(rawItem, nowMs);
      if (!item) {
        continue;
      }
      const existing = sql
        .exec<{ status: string | null; updated_at_ms: number }>(
          'SELECT status, updated_at_ms FROM tracker_marks WHERE date_iso = ? AND prayer_id = ?',
          item.dateIso,
          item.prayerId
        )
        .toArray()[0];

      if (existing) {
        if (existing.updated_at_ms > item.updatedAtMs) {
          conflictTracker.push({
            dateIso: item.dateIso,
            prayerId: item.prayerId,
            status: (existing.status as PrayerMark | null) ?? null,
            updatedAtMs: existing.updated_at_ms
          });
          continue;
        }
        if (existing.status === item.status && existing.updated_at_ms === item.updatedAtMs) {
          continue;
        }
      }

      const assignedRev = nextRev();
      sql.exec(
        `INSERT INTO tracker_marks (date_iso, prayer_id, status, updated_at_ms, rev)
         VALUES (?, ?, ?, ?, ?)
         ON CONFLICT(date_iso, prayer_id) DO UPDATE SET
           status = excluded.status,
           updated_at_ms = excluded.updated_at_ms,
           rev = excluded.rev`,
        item.dateIso,
        item.prayerId,
        item.status,
        item.updatedAtMs,
        assignedRev
      );
      acceptedTracker.push(item);
    }

    for (const [section, item, serialized] of sanitizePrefEntries(payload.prefs, nowMs)) {
      const existing = sql
        .exec<{ value_json: string; updated_at_ms: number }>(
          'SELECT value_json, updated_at_ms FROM pref_sections WHERE section = ?',
          section
        )
        .toArray()[0];

      if (existing) {
        if (existing.updated_at_ms > item.updatedAtMs) {
          try {
            conflictPrefs[section] = {
              value: JSON.parse(existing.value_json),
              updatedAtMs: existing.updated_at_ms
            };
          } catch {
          }
          continue;
        }
        if (existing.value_json === serialized && existing.updated_at_ms === item.updatedAtMs) {
          continue;
        }
      }

      const assignedRev = nextRev();
      sql.exec(
        `INSERT INTO pref_sections (section, value_json, updated_at_ms, rev)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(section) DO UPDATE SET
           value_json = excluded.value_json,
           updated_at_ms = excluded.updated_at_ms,
           rev = excluded.rev`,
        section,
        serialized,
        item.updatedAtMs,
        assignedRev
      );
      acceptedPrefs[section] = item;
    }

    if (bumped) {
      this.setRev(rev);
    }

    const serverTimeMs = Date.now();
    const hasChanges = acceptedTracker.length > 0 || Object.keys(acceptedPrefs).length > 0;
    if (hasChanges) {
      this.broadcastDelta(originClientId, rev, serverTimeMs, acceptedTracker, acceptedPrefs);
    }

    return {
      rev,
      serverTimeMs,
      acceptedTracker,
      acceptedPrefs,
      conflicts: { tracker: conflictTracker, prefs: conflictPrefs }
    };
  }

  private broadcastDelta(
    originClientId: string,
    rev: number,
    serverTimeMs: number,
    tracker: TrackerSyncItem[],
    prefs: PrefSyncMap
  ): void {
    const frame = JSON.stringify({
      type: 'delta',
      originClientId,
      rev,
      serverTimeMs,
      tracker,
      prefs
    });
    const now = Date.now();
    for (const socket of this.ctx.getWebSockets()) {
      const attachment = socket.deserializeAttachment() as WsAttachment | null;
      if (attachment && attachment.expiresAtMs > 0 && attachment.expiresAtMs <= now) {
        try {
          socket.close(4001, 'Session expired');
        } catch {
        }
        continue;
      }
      if (originClientId && attachment?.clientId === originClientId) {
        continue;
      }
      try {
        socket.send(frame);
      } catch {
      }
    }
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);

    if (url.pathname === '/ws') {
      if (request.headers.get('Upgrade')?.toLowerCase() !== 'websocket') {
        return new Response('Expected WebSocket upgrade', { status: 426 });
      }
      const clientId = (url.searchParams.get('clientId') || crypto.randomUUID()).slice(0, 64);
      const sessionId = (request.headers.get('X-Nida-Session-Id') || '').slice(0, 64);
      const expiresAtMs = Number(request.headers.get('X-Nida-Session-Expires-Ms') || '0') || 0;
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.ctx.acceptWebSocket(server, [clientId]);
      server.serializeAttachment({ clientId, sessionId, expiresAtMs } satisfies WsAttachment);
      return new Response(null, { status: 101, webSocket: client });
    }

    if (url.pathname === '/snapshot' && request.method === 'GET') {
      const sinceRev = Math.max(0, Number(url.searchParams.get('sinceRev') || '0') || 0);
      return Response.json(this.readSnapshot(sinceRev));
    }

    if (url.pathname === '/push' && request.method === 'POST') {
      const contentLengthHeader = request.headers.get('Content-Length');
      if (contentLengthHeader !== null) {
        const contentLength = Number(contentLengthHeader);
        if (Number.isFinite(contentLength) && contentLength > MAX_HTTP_PUSH_BYTES) {
          return Response.json({ error: 'Sync payload too large.' }, { status: 413 });
        }
      }

      const rawText = await request.text().catch(() => null);
      if (rawText === null) {
        return Response.json({ error: 'Invalid sync payload' }, { status: 400 });
      }
      if (
        rawText.length > MAX_HTTP_PUSH_BYTES ||
        new TextEncoder().encode(rawText).byteLength > MAX_HTTP_PUSH_BYTES
      ) {
        return Response.json({ error: 'Sync payload too large.' }, { status: 413 });
      }

      let payload: SyncPushPayload | null = null;
      try {
        payload = JSON.parse(rawText) as SyncPushPayload;
      } catch {
        payload = null;
      }
      if (!payload || typeof payload !== 'object') {
        return Response.json({ error: 'Invalid sync payload' }, { status: 400 });
      }
      if (Array.isArray(payload.tracker) && payload.tracker.length > MAX_BATCH_TRACKER) {
        return Response.json(
          { error: `Too many tracker entries in one batch (max ${MAX_BATCH_TRACKER}).` },
          { status: 400 }
        );
      }
      const originClientId = typeof payload.clientId === 'string' ? payload.clientId.slice(0, 64) : '';
      const result = this.applyPush(payload, originClientId);
      return Response.json({ ok: true, ...result });
    }

    if (url.pathname === '/revoke-session' && request.method === 'POST') {
      const sessionId = url.searchParams.get('sessionId') || '';
      if (sessionId) {
        for (const socket of this.ctx.getWebSockets()) {
          const attachment = socket.deserializeAttachment() as WsAttachment | null;
          if (attachment?.sessionId === sessionId) {
            try {
              socket.send(JSON.stringify({ type: 'session_revoked' }));
              socket.close(4001, 'Session revoked');
            } catch {
            }
          }
        }
      }
      return Response.json({ ok: true });
    }

    if (url.pathname === '/purge' && request.method === 'DELETE') {
      for (const socket of this.ctx.getWebSockets()) {
        try {
          socket.send(JSON.stringify({ type: 'account_deleted' }));
          socket.close(1000, 'Account deleted');
        } catch {
        }
      }
      await this.ctx.storage.deleteAll();
      this.initialized = false;
      return Response.json({ ok: true });
    }

    return Response.json({ error: 'Not found' }, { status: 404 });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== 'string') {
      return;
    }
    if (message === 'ping') {
      ws.send('pong');
      return;
    }

    const attachment = ws.deserializeAttachment() as WsAttachment | null;
    if (attachment && attachment.expiresAtMs > 0 && attachment.expiresAtMs <= Date.now()) {
      try {
        ws.send(JSON.stringify({ type: 'session_revoked' }));
        ws.close(4001, 'Session expired');
      } catch {
      }
      return;
    }

    if (message.length > MAX_WS_MESSAGE_CHARS) {
      ws.send(JSON.stringify({ type: 'error', message: 'Sync frame too large.' }));
      return;
    }

    let parsed: WsClientMessage;
    try {
      parsed = JSON.parse(message) as WsClientMessage;
    } catch {
      ws.send(JSON.stringify({ type: 'error', message: 'Invalid JSON frame' }));
      return;
    }

    const clientId = attachment?.clientId || '';

    if (parsed.type === 'hello') {
      const sinceRev = Math.max(0, Number(parsed.sinceRev || 0) || 0);
      const snapshot = this.readSnapshot(sinceRev);
      ws.send(JSON.stringify({ type: 'snapshot', ...snapshot }));
      return;
    }

    if (parsed.type === 'push') {
      if (Array.isArray(parsed.tracker) && parsed.tracker.length > MAX_BATCH_TRACKER) {
        ws.send(
          JSON.stringify({
            type: 'error',
            requestId: parsed.requestId ?? null,
            message: `Too many tracker entries in one batch (max ${MAX_BATCH_TRACKER}).`
          })
        );
        return;
      }
      const result = this.applyPush({ tracker: parsed.tracker, prefs: parsed.prefs }, clientId);
      ws.send(
        JSON.stringify({
          type: 'ack',
          requestId: parsed.requestId ?? null,
          rev: result.rev,
          serverTimeMs: result.serverTimeMs,
          conflicts: result.conflicts
        })
      );
      return;
    }

    if (parsed.type === 'ping') {
      ws.send(JSON.stringify({ type: 'pong', serverTimeMs: Date.now() }));
    }
  }

  async webSocketClose(ws: WebSocket, code: number, reason: string): Promise<void> {
    try {
      ws.close(code, reason);
    } catch {
    }
  }
}
