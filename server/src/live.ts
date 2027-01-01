import type pg from 'pg';
import type { WebSocket } from 'ws';
import { readAlarms, viewFor } from './alarms.ts';
import type { Config } from './config.ts';
import type { ClientDb } from './clients.ts';
import type { Database, Queryable } from './db.ts';
import { minAppVersion, type OfficerSession } from './officers.ts';
import { claimRoutes, positionsFor, readPositions, savePosition, saveRoute, sweepPositions } from './positions.ts';
import { saveReadiness } from './readiness.ts';

const CHANNEL = 'duress';
type Notice = { kind: 'ended'; sessionId: string } | { kind: 'settings' | 'alarms' | 'positions'; clientId: string };

/** Tell every server copy about a change. Sent when the surrounding transaction commits. Ids only. */
export async function notify(q: Queryable, notice: Notice): Promise<void> {
  await q.query('select pg_notify($1, $2)', [CHANNEL, JSON.stringify(notice)]);
}

interface Phone { socket: WebSocket; session: OfficerSession; missed: number; savedAt: number }
/** Phones of one client waiting for a list. */
interface Waiting { db: ClientDb; everyone: boolean; phones: Set<Phone> }
/** A list phones are sent: how to read it once, the message for each phone, and the least time between two. */
interface List { read(db: ClientDb): Promise<(accountId: string) => object>; gapMs: number; waiting: Map<string, Waiting> }
/** The newest position of each officer, still to be written. */
interface Unsaved { db: ClientDb; newest: Map<string, { phone: Phone; sent: Record<string, unknown>; at: number }> }

/** In a straight line. Further away, walking is never faster. */
const WALK_WITHIN_M = 1_000;

const VERSION = /^\d{1,4}\.\d{1,4}\.\d{1,4}$/;

/** The phones connected to this server copy. */
export class Live {
  #db: Database;
  #config: Config;
  #phones = new Map<string, Set<Phone>>();
  #alarms: List = {
    gapMs: 0, waiting: new Map(),
    async read(db) {
      const { revision, alarms } = await readAlarms(db);
      return (me) => ({ type: 'alarms', revision, alarms: alarms.map((a) => viewFor(a, me)) });
    },
  };
  // Apart from alarms, so that nothing about positions can hold one up.
  #positions: List = {
    gapMs: 1_000, waiting: new Map(),
    async read(db) {
      const all = await readPositions(db);
      return (me) => ({ type: 'positions', alarms: positionsFor(all, me) });
    },
  };
  #unsaved = new Map<string, Unsaved>();
  /** Clients whose routes are being looked at. */
  #routing = new Set<string>();
  /** The last route still to be saved, by client. One at a time, so they never use up the connections that alarms need. */
  #routeSaves = new Map<string, Promise<unknown>>();
  #listener: pg.Client | undefined;
  #timer: NodeJS.Timeout | undefined;
  #sweeper: NodeJS.Timeout | undefined;
  #stopped = false;
  #sweeping = false;
  #relistening = false;

  #changed: (clientId: string) => void;

  /** `changed` is told of every change to a client's alarms, on whichever server copy it was made. */
  constructor(db: Database, config: Config, changed: (clientId: string) => void = () => undefined) {
    this.#changed = changed;
    this.#db = db;
    this.#config = config;
  }

  async start(): Promise<void> {
    await this.#listen();
    this.#timer = setInterval(() => this.#tick(), this.#config.pingMs);
    this.#sweeper = setInterval(() => this.#quietly(this.#sweep()), 2 * this.#config.pingMs);
  }

  async stop(): Promise<void> {
    this.#stopped = true;
    clearInterval(this.#timer);
    clearInterval(this.#sweeper);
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
    this.#tell(session.db, phone);
  }

  #send(phone: Phone, message: object): void {
    if (phone.socket.readyState === phone.socket.OPEN) phone.socket.send(JSON.stringify(message));
  }

  async #receive(phone: Phone, data: string): Promise<void> {
    let m: any;
    try { m = JSON.parse(data); } catch { /* refused below */ }
    if (m?.type === 'position') return this.#keepPosition(phone, m);
    const setup = m?.setup;
    const fine = m?.type === 'readiness' && typeof m.appVersion === 'string' && VERSION.test(m.appVersion)
      && setup && typeof setup === 'object' && Object.values(setup).every((v) => typeof v === 'boolean');
    if (!fine) return phone.socket.close(1008);
    const at = await saveReadiness(phone.session.db, phone.session.sessionId, setup, m.appVersion);
    if (at) {
      this.#send(phone, { type: 'heard', at: at.toISOString() });
      this.#tellList(this.#alarms, phone.session.db, phone);
    } else await this.#recheck(phone.session.sessionId);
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

  /** One write at a time for each client, so positions never use up the connections that alarms need. */
  #keepPosition(phone: Phone, sent: Record<string, unknown>): void {
    const { db, officer } = phone.session;
    const busy = this.#unsaved.get(db.client.id);
    const u = busy ?? { db, newest: new Map() };
    u.newest.set(officer.id, { phone, sent, at: Date.now() });
    if (busy) return;
    this.#unsaved.set(db.client.id, u);
    this.#quietly(this.#savePositions(u).finally(() => this.#unsaved.delete(db.client.id)));
  }

  async #savePositions(u: Unsaved): Promise<void> {
    // One round at a time, each ending with a notice. Those that arrive meanwhile wait for the next round.
    while (u.newest.size) {
      let saved = false;
      const round = u.newest;
      u.newest = new Map();
      for (const { phone, sent, at } of round.values()) {
        const age = typeof sent.age === 'number' ? sent.age + Date.now() - at : sent.age;
        if (await savePosition(phone.session, { ...sent, age })) saved = true;
      }
      if (!saved) continue;
      await notify(u.db.pool, { kind: 'positions', clientId: u.db.client.id });
      this.#quietly(this.#findRoutes(u.db));
    }
  }

  /** Nothing waits for this. Without an answer, distances stay in a straight line. */
  async #findRoutes(db: ClientDb): Promise<void> {
    const { router } = this.#config, id = db.client.id;
    if (!router || this.#routing.has(id)) return;
    this.#routing.add(id);
    const due = await claimRoutes(db).finally(() => this.#routing.delete(id));
    await Promise.all(due.map(async (d) => {
      const ways = await Promise.all([router(d.from, d.to, false), d.metres < WALK_WITHIN_M ? router(d.from, d.to, true) : null]);
      const best = ways.filter((w) => w !== null).sort((a, b) => a.seconds - b.seconds)[0];
      if (!best) return;
      const before = this.#routeSaves.get(id);
      const saved = (async () => {
        await before?.catch(() => undefined);
        if (await saveRoute(db, d, best)) await notify(db.pool, { kind: 'positions', clientId: id });
      })();
      this.#routeSaves.set(id, saved);
      await saved.finally(() => { if (this.#routeSaves.get(id) === saved) this.#routeSaves.delete(id); });
    }));
  }

  async #sweep(): Promise<void> {
    // Slow sweeps must not pile up and use the connections that alarms need.
    if (this.#sweeping) return;
    this.#sweeping = true;
    try {
      await this.#sweepAll();
    } finally {
      this.#sweeping = false;
    }
  }

  async #sweepAll(): Promise<void> {
    const { rows } = await this.#db.control.query<{ id: string }>('select id from clients');
    for (const { id } of rows) {
      if (this.#stopped) return;
      // Trouble at one client must not keep positions at the next.
      await this.#db.forClient(id).then(sweepPositions).catch((e: Error) => this.#config.log(`error live ${e.name}`));
    }
  }

  /** Everything about alarms, to one phone or to all of a client's phones. */
  #tell(db: ClientDb, only?: Phone): void {
    this.#tellList(this.#alarms, db, only);
    this.#tellList(this.#positions, db, only);
  }

  /**
   * Only one read of a list runs at a time for each client, so lists go out in order, and phones
   * that ask meanwhile share the next one.
   */
  #tellList(list: List, db: ClientDb, only?: Phone): void {
    const id = db.client.id;
    const waiting = list.waiting.get(id);
    const w = waiting ?? { db, everyone: false, phones: new Set<Phone>() };
    if (only) w.phones.add(only);
    else w.everyone = true;
    if (waiting) return;
    list.waiting.set(id, w);
    void this.#sendList(list, id, w);
  }

  async #sendList(list: List, clientId: string, w: Waiting): Promise<void> {
    while (!this.#stopped && (w.everyone || w.phones.size)) {
      const { everyone, phones } = w;
      w.everyone = false;
      w.phones = new Set();
      let wait = list.gapMs;
      try {
        const messageFor = await list.read(w.db);
        for (const p of everyone ? this.#phonesOf(clientId) : phones) this.#send(p, messageFor(p.session.officer.id));
      } catch (e) {
        this.#config.log(`error live ${(e as Error).name}`);
        w.everyone ||= everyone;
        for (const p of phones) if (p.socket.readyState === p.socket.OPEN) w.phones.add(p);
        wait = Math.max(wait, 500);
      }
      if (wait) await new Promise((r) => { setTimeout(r, wait).unref(); });
    }
    list.waiting.delete(clientId);
  }

  #phonesOf(clientId: string): Phone[] {
    return [...this.#phones.values()].flatMap((s) => [...s]).filter((p) => p.session.db.client.id === clientId);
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
      if (notice.kind === 'alarms') this.#changed(notice.clientId);
      if (notice.kind === 'alarms' || notice.kind === 'positions') {
        const db = this.#phonesOf(notice.clientId)[0]?.session.db;
        if (db && notice.kind === 'alarms') this.#tell(db);
        else if (db) this.#tellList(this.#positions, db);
      } else this.#quietly(notice.kind === 'ended' ? this.#recheck(notice.sessionId) : this.#settings(notice.clientId));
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
        // Notices sent while the connection was down are gone, so look at everything again. Alarms first.
        for (const db of new Map([...this.#phones.values()].flatMap((s) => [...s]).map((p) => [p.session.db.client.id, p.session.db])).values()) this.#tell(db);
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
