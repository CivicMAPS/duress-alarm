import type pg from 'pg';
import type { WebSocket } from 'ws';
import type { Config } from './config.ts';
import type { Database, Queryable } from './db.ts';
import { minAppVersion, type OfficerSession } from './officers.ts';
import { saveReadiness } from './readiness.ts';

const CHANNEL = 'duress';
type Notice = { kind: 'ended'; sessionId: string } | { kind: 'settings' | 'alarms'; clientId: string };

/** Tell every server copy about a change. Sent when the surrounding transaction commits. Ids only. */
export async function notify(q: Queryable, notice: Notice): Promise<void> {
  await q.query('select pg_notify($1, $2)', [CHANNEL, JSON.stringify(notice)]);
}

interface Phone { socket: WebSocket; session: OfficerSession; missed: number; savedAt: number }

const VERSION = /^\d{1,4}\.\d{1,4}\.\d{1,4}$/;

/** The phones connected to this server copy. */
export class Live {
  #db: Database;
  #config: Config;
  #phones = new Map<string, Set<Phone>>();
  #listener: pg.Client | undefined;
  #timer: NodeJS.Timeout | undefined;
  #stopped = false;
  #relistening = false;

  constructor(db: Database, config: Config) {
    this.#db = db;
    this.#config = config;
  }

  async start(): Promise<void> {
    await this.#listen();
    this.#timer = setInterval(() => this.#tick(), this.#config.pingMs);
  }

  async stop(): Promise<void> {
    this.#stopped = true;
    clearInterval(this.#timer);
    await this.#listener?.end().catch(() => undefined);
  }

  async attach(socket: WebSocket, session: OfficerSession): Promise<void> {
    const phone: Phone = { socket, session, missed: 0, savedAt: 0 };
    const mine = this.#phones.get(session.sessionId) ?? new Set();
    this.#phones.set(session.sessionId, mine.add(phone));
    socket.on('error', () => undefined);
    socket.on('close', () => {
      mine.delete(phone);
      if (!mine.size && this.#phones.get(session.sessionId) === mine) this.#phones.delete(session.sessionId);
    });
    socket.on('pong', () => {
      phone.missed = 0;
      this.#quietly(this.#answered(phone));
    });
    socket.on('message', (data) => {
      phone.missed = 0;
      this.#receive(phone, String(data)).catch((e: Error) => {
        this.#config.log(`error live ${e.name}`);
        socket.close(1011);
      });
    });
    this.#send(phone, { type: 'hello', minAppVersion: await minAppVersion(session.db) });
    // The session may have ended between checking the token and joining the list above.
    await this.#recheck(session.sessionId);
  }

  #send(phone: Phone, message: object): void {
    if (phone.socket.readyState === phone.socket.OPEN) phone.socket.send(JSON.stringify(message));
  }

  async #receive(phone: Phone, data: string): Promise<void> {
    let m: any;
    try { m = JSON.parse(data); } catch { /* refused below */ }
    const setup = m?.setup;
    const fine = m?.type === 'readiness' && typeof m.appVersion === 'string' && VERSION.test(m.appVersion)
      && setup && typeof setup === 'object' && Object.values(setup).every((v) => typeof v === 'boolean');
    if (!fine) return phone.socket.close(1008);
    const at = await saveReadiness(phone.session.db, phone.session.sessionId, setup, m.appVersion);
    if (at) this.#send(phone, { type: 'heard', at: at.toISOString() });
    else await this.#recheck(phone.session.sessionId);
  }

  /**
   * A phone's own report timer stops while it sleeps, but it still answers pings. That is hearing
   * from it, so it must not show as "Not heard from". Saved every second ping, not every one.
   */
  async #answered(phone: Phone): Promise<void> {
    if (Date.now() - phone.savedAt < 1.5 * this.#config.pingMs) return;
    phone.savedAt = Date.now();
    await phone.session.db.pool.query('update readiness set heard_at = now() where session_id = $1', [phone.session.sessionId]);
  }

  /** Disconnect a session's phones if it has ended, saying why. */
  async #recheck(sessionId: string): Promise<void> {
    const phones = [...this.#phones.get(sessionId) ?? []];
    if (!phones[0]) return;
    const { rows } = await phones[0].session.db.pool.query('select ended_at, ended_reason from sessions where id = $1', [sessionId]);
    if (!rows[0]?.ended_at) return;
    for (const p of phones) {
      this.#send(p, { type: 'signed_off', reason: rows[0].ended_reason, at: rows[0].ended_at.toISOString() });
      p.socket.close(4001);
    }
  }

  async #settings(clientId?: string): Promise<void> {
    const versions = new Map<string, string>();
    for (const phones of [...this.#phones.values()]) for (const p of phones) {
      const id = p.session.db.client.id;
      if (clientId && id !== clientId) continue;
      if (!versions.has(id)) versions.set(id, await minAppVersion(p.session.db));
      this.#send(p, { type: 'settings', minAppVersion: versions.get(id) });
    }
  }

  async #listen(): Promise<void> {
    const c = await this.#db.connect();
    const lost = () => {
      if (this.#listener !== c) return;
      this.#listener = undefined;
      c.end().catch(() => undefined);
      this.#relisten(100);
    };
    c.on('error', lost);
    c.on('end', lost);
    c.on('notification', (n) => {
      const notice = JSON.parse(n.payload ?? '{}') as Notice;
      this.#quietly(notice.kind === 'ended' ? this.#recheck(notice.sessionId) : this.#settings(notice.clientId));
    });
    try {
      await c.query(`listen ${CHANNEL}`);
    } catch (e) {
      c.end().catch(() => undefined);
      throw e;
    }
    if (this.#stopped) await c.end();
    else this.#listener = c;
  }

  /** Only one of these runs at a time, however many things go wrong together. */
  #relisten(wait: number): void {
    if (this.#stopped || this.#relistening) return;
    this.#relistening = true;
    setTimeout(async () => {
      let next: number | undefined;
      try {
        if (this.#stopped) return;
        if (!this.#listener) await this.#listen();
        // Notices sent while the connection was down are gone, so look at everything again.
        for (const id of [...this.#phones.keys()]) await this.#recheck(id);
        await this.#settings();
        if (!this.#listener) next = 100; // Lost again meanwhile.
      } catch {
        next = Math.min(wait * 2, 5_000);
      } finally {
        this.#relistening = false;
      }
      if (next) this.#relisten(next);
    }, wait).unref();
  }

  #tick(): void {
    for (const phones of this.#phones.values()) for (const p of phones) {
      if (p.missed >= 2) { p.socket.terminate(); continue; }
      p.missed++;
      if (p.socket.readyState === p.socket.OPEN) p.socket.ping();
    }
    // Finds a listening connection that died without a word.
    const c = this.#listener;
    if (c) c.query({ text: 'select 1', query_timeout: 5_000 } as pg.QueryConfig).catch(() => c.emit('end'));
  }

  #quietly(work: Promise<void>): void {
    work.catch((e: Error) => this.#config.log(`error live ${e.name}`));
  }
}
