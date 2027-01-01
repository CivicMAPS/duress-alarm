import { randomUUID } from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import type { WebSocket } from 'ws';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Point, Route, Router } from '../src/routes.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { addAccount, freshDatabase } from './helpers.ts';

const PASSWORD = 'correct horse battery';
let db: Database, alpha: ClientDb, beta: ClientDb, one: FastifyInstance, two: FastifyInstance, hash: string, n = 0;
const logged: string[] = [];
/** Stands in for Google on both servers. */
const asked: { from: Point; to: Point; walk: boolean }[] = [];
let answers: (walk: boolean) => Route | null | Promise<Route | null> = () => null;
const router: Router = async (from, to, walk) => { asked.push({ from, to, walk }); return answers(walk); };
const config = testConfig({ router, pingMs: 100, log: (line) => logged.push(line) });

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  beta = await db.forClient((await createClient(db, { code: 'BETA', name: 'Beta', timeZone: 'Australia/Brisbane' })).id);
  hash = await hashPassword(PASSWORD);
  one = await buildApp(db, config);
  two = await buildApp(db, config);
});
beforeEach(() => alpha.pool.query('truncate alarms, acknowledgements, positions, routes cascade'));
afterAll(() => Promise.all([one.close(), two.close()]));

interface Phone { id: string; number: string; ws: WebSocket; alarms: any[]; positions: any[]; call: (path: string, payload?: object) => Promise<any>; at: (lat: number, more?: object) => void }

async function phone(app = one, client = alpha): Promise<Phone> {
  const number = `N${++n}`;
  const id = await addAccount(client, { number, lastName: 'TEST', passwordHash: hash });
  const r = await app.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: client.client.code, login: number, password: PASSWORD, appVersion: '1.0.0' } });
  const headers = { authorization: `Bearer ${r.json().token}` };
  const alarms: any[] = [], positions: any[] = [];
  await app.ready();
  const ws = await app.injectWS('/api/officer/live', { headers } as never, {
    onInit: (s) => {
      (s as any)._autoPong = true;
      s.on('message', (d) => { const m = JSON.parse(String(d)); if (m.type === 'alarms') alarms.push(m.alarms); if (m.type === 'positions') positions.push(m.alarms); });
    },
  });
  await vi.waitFor(() => expect(alarms.length * positions.length).toBeGreaterThan(0), { timeout: 3_000 });
  return {
    id, number, ws, alarms, positions,
    call: async (path, payload = {}) => (await app.inject({ method: 'POST', url: `/api/officer/${path}`, payload, headers })).json(),
    // In the open ocean.
    at: (lat, more = {}) => ws.send(JSON.stringify({ type: 'position', lat, lon: 0.0717, accuracy: 8, age: 0, ...more })),
  };
}
const raise = async (p: Phone) => (await p.call('alarms', { phoneId: randomUUID(), by: 'button' })).alarm.id as string;
const cancel = (p: Phone) => p.call('alarms/cancel', { outcome: 'false_alarm' });
const shows = (p: Phone, want: object) => vi.waitFor(() => expect(p.positions.at(-1)).toEqual([expect.objectContaining(want)]), { timeout: 4_000 });
const pause = (ms: number) => new Promise((r) => setTimeout(r, ms));

test('positions reach phones on both servers, each its own view, and no other client', async () => {
  const smith = await phone(one), jones = await phone(two), lee = await phone(one), stranger = await phone(one, beta);
  const id = await raise(smith);
  await jones.call(`alarms/${id}/acknowledge`);
  smith.at(0.01);
  await shows(jones, { id, officer: { lat: 0.01, lon: 0.0717, accuracy: 8, age: expect.any(Number) } });
  jones.at(0.02);
  await shows(smith, { responders: [expect.objectContaining({ number: jones.number, position: expect.objectContaining({ lat: 0.02 }), distance: 1112 })] });
  await shows(lee, { id });
  for (const p of [jones, lee]) expect(JSON.stringify(p.positions)).not.toContain('0.02');
  expect(stranger.positions.every((l) => l.length === 0)).toBe(true);
});

test('many positions in one second become few messages, ending with the newest', async () => {
  const smith = await phone(one), jones = await phone(two);
  await raise(smith);
  await vi.waitFor(() => expect(jones.positions.at(-1)).toHaveLength(1), { timeout: 3_000 });
  await pause(1_100);
  const before = jones.positions.length;
  for (let i = 1; i <= 30; i++) smith.at(i / 1000);
  await pause(900);
  expect(jones.positions.length - before).toBeLessThanOrEqual(2);
  await shows(jones, { officer: expect.objectContaining({ lat: 0.03 }) });
});

test('a position that arrives while another is being announced is not lost', async () => {
  const smith = await phone();
  await raise(smith);
  for (let i = 1; i <= 40; i++) {
    smith.at(i / 1000);
    await pause(i % 4);
  }
  await pause(100);
  expect((await alpha.pool.query('select lat from positions')).rows).toEqual([{ lat: 0.04 }]);
});

test('a phone that connects during an alarm is told at once, and everyone when it ends', async () => {
  const smith = await phone(one);
  const id = await raise(smith);
  smith.at(0.01);
  await shows(smith, { officer: expect.objectContaining({ lat: 0.01 }) });
  const late = await phone(two);
  expect(late.positions[0]).toEqual([expect.objectContaining({ id, officer: expect.objectContaining({ lat: 0.01 }) })]);
  await cancel(smith);
  for (const p of [smith, late]) await vi.waitFor(() => expect(p.positions.at(-1)).toEqual([]), { timeout: 3_000 });
  smith.at(0.05);
  await pause(200);
  expect((await alpha.pool.query('select 1 from positions')).rowCount).toBe(0);
});

test('trouble with positions never holds up an alarm', async () => {
  const smith = await phone(one), jones = await phone(two), lee = await phone(two);
  await alpha.pool.query('alter table positions rename to hidden');
  try {
    const first = await raise(smith);
    smith.at(0.01);
    await vi.waitFor(() => expect(jones.alarms.at(-1)).toHaveLength(1), { timeout: 400 });
    expect((await jones.call(`alarms/${first}/acknowledge`)).alarm.responding).toBe(true);
    await raise(lee);
    await vi.waitFor(() => expect(smith.alarms.at(-1)).toHaveLength(2), { timeout: 400 });
    expect(smith.ws.readyState).toBe(smith.ws.OPEN);
  } finally {
    await alpha.pool.query('alter table hidden rename to positions');
  }
  smith.at(0.02);
  await vi.waitFor(() => expect(JSON.stringify(jones.positions.at(-1))).toContain('0.02'), { timeout: 4_000 });
});

test('trouble at one client does not keep positions at another', async () => {
  const id = await addAccount(beta, { number: `N${++n}`, passwordHash: hash });
  await alpha.pool.query('alter table positions rename to hidden');
  try {
    await beta.pool.query('insert into positions (account_id, lat, lon, accuracy, taken_at) values ($1, 0, 0, 1, now())', [id]);
    await vi.waitFor(async () => expect((await beta.pool.query('select 1 from positions')).rowCount).toBe(0), { timeout: 2_000 });
  } finally {
    await alpha.pool.query('alter table hidden rename to positions');
  }
});

test('a position waiting for the database leaves room for alarms', async () => {
  const smith = await phone(one), jones = await phone(one);
  const crowd = await Promise.all(Array.from({ length: 12 }, () => phone(one)));
  const id = await raise(smith);
  for (const p of crowd) await p.call(`alarms/${id}/acknowledge`);
  const c = await alpha.pool.connect();
  try {
    await c.query('begin');
    await c.query('lock table positions in access exclusive mode');
    for (const p of crowd) p.at(0.01);
    await pause(100);
    const t = Date.now();
    await raise(jones);
    expect(Date.now() - t).toBeLessThan(500);
  } finally {
    await c.query('rollback');
    c.release();
  }
});

test('a stuck or missing position table never stops an alarm from ending', async () => {
  const smith = await phone(one), jones = await phone(two);
  for (const trouble of ['lock table positions in access exclusive mode', 'alter table positions rename to hidden']) {
    const id = await raise(smith);
    await jones.call(`alarms/${id}/acknowledge`);
    smith.at(0.01);
    await shows(jones, { officer: expect.objectContaining({ lat: 0.01 }) });
    const c = await alpha.pool.connect();
    const missing = trouble.startsWith('alter');
    try {
      if (!missing) await c.query('begin');
      await c.query(trouble);
      // One of these is already waiting for the table when the alarm is cancelled.
      for (const p of [smith, jones]) p.at(0.02);
      await pause(100);
      const t = Date.now();
      expect((await cancel(smith)).alarm.outcome).toBe('false_alarm');
      const next = await raise(smith);
      expect((await jones.call(`alarms/${next}/acknowledge`)).alarm.responding).toBe(true);
      await cancel(smith);
      expect(Date.now() - t).toBeLessThan(2_000);
    } finally {
      await c.query(missing ? 'alter table hidden rename to positions' : 'rollback');
      c.release();
    }
    await vi.waitFor(async () => expect((await alpha.pool.query('select 1 from positions')).rowCount).toBe(0), { timeout: 2_000 });
  }
}, 15_000);

test('colleagues still see positions when more arrive than the database can keep up with', async () => {
  const smith = await phone(one), jones = await phone(two);
  await raise(smith);
  await vi.waitFor(() => expect(jones.positions.at(-1)).toHaveLength(1), { timeout: 3_000 });
  await alpha.pool.query("create function slow() returns trigger language plpgsql as 'begin perform pg_sleep(0.05); return new; end'");
  await alpha.pool.query('create trigger slow before insert on positions for each row execute function slow()');
  try {
    for (let i = 0; i < 250; i++) {
      smith.at(0.01);
      await pause(10);
    }
    expect(jones.positions.at(-1)).toEqual([expect.objectContaining({ officer: expect.objectContaining({ lat: 0.01 }) })]);
  } finally {
    await alpha.pool.query('drop function slow cascade');
  }
}, 15_000);

test('a position that makes no sense is ignored, and the phone stays connected', async () => {
  const smith = await phone();
  await raise(smith);
  for (const more of [{ lat: 91 }, { lon: 'x' }, { accuracy: null }, { age: -5 }]) smith.at(0.01, more);
  await pause(200);
  expect((await alpha.pool.query('select 1 from positions')).rowCount).toBe(0);
  expect(smith.ws.readyState).toBe(smith.ws.OPEN);
  smith.at(0.01);
  await shows(smith, { officer: expect.objectContaining({ lat: 0.01 }) });
});

test('anything left behind is swept away', async () => {
  await alpha.pool.query('insert into positions (account_id, lat, lon, accuracy, taken_at) values ($1, 0, 0, 1, now())', [await addAccount(alpha, { number: `N${++n}` })]);
  await vi.waitFor(async () => expect((await alpha.pool.query('select 1 from positions')).rowCount).toBe(0), { timeout: 2_000 });
});

test('no coordinate is ever logged', () => {
  expect(logged.length).toBeGreaterThan(0); // The trouble above was.
  expect(logged.join('\n')).not.toMatch(/0\.0\d|lat|lon/);
});

const way = (seconds: number, walk = false): Route => ({ seconds, metres: 1_200, line: 'abc', walk });
async function onTheWay(lat: number) {
  const smith = await phone(one), jones = await phone(two);
  const id = await raise(smith);
  await jones.call(`alarms/${id}/acknowledge`);
  asked.length = 0;
  smith.at(0);
  await shows(jones, { officer: expect.objectContaining({ lat: 0 }) });
  jones.at(lat);
  return { smith, jones };
}

test('a route reaches the responder and its time the officer, from one request by two servers', async () => {
  answers = () => way(360);
  const { smith, jones } = await onTheWay(0.02);
  await shows(jones, { route: { ...way(360), age: expect.any(Number) } });
  await shows(smith, { route: null, responders: [expect.objectContaining({ distance: 2_224, route: { seconds: 360, metres: 1_200, walk: false } })] });
  for (let i = 0; i < 5; i++) {
    smith.at(0.0001 * i);
    jones.at(0.02 - 0.0001 * i);
    await pause(250);
  }
  expect(asked).toEqual([{ from: { lat: 0.02, lon: 0.0717 }, to: { lat: 0, lon: 0.0717 }, walk: false }]);
});

test('within 1 km a walk is asked for too, and the faster way is shown', async () => {
  for (const [drive, walk, best] of [[way(300), way(200, true), way(200, true)], [way(100), way(200, true), way(100)], [null, way(200, true), way(200, true)], [way(300), null, way(300)]] as const) {
    answers = (w) => w ? walk : drive;
    const { jones } = await onTheWay(0.0089);
    await shows(jones, { route: { ...best, age: expect.any(Number) } });
    expect(asked.map((a) => a.walk).sort()).toEqual([false, true]);
    await alpha.pool.query('truncate alarms, acknowledgements, positions, routes cascade');
  }
});

test('without a route, or while one is still awaited, positions and distances go on', async () => {
  let late: (r: Route | null) => void = () => {};
  for (const reply of [() => null, () => { throw new Error('unexpected'); }, () => new Promise<Route | null>((r) => { late = r; })]) {
    answers = reply;
    const { smith, jones } = await onTheWay(0.02);
    await shows(smith, { responders: [expect.objectContaining({ distance: 2_224, route: null })] });
    jones.at(0.03);
    await shows(smith, { responders: [expect.objectContaining({ distance: 3_336, route: null })] });
    await cancel(smith);
    await vi.waitFor(() => expect(jones.positions.at(-1)).toEqual([]), { timeout: 3_000 });
    await alpha.pool.query('truncate alarms, acknowledgements, positions, routes cascade');
  }
  late(way(360));
  await pause(200);
  expect((await alpha.pool.query('select * from routes')).rows).toEqual([]);
  expect(logged.join()).not.toMatch(/0\.0[23]/);
});

test('many routes waiting for the database leave room for alarms', async () => {
  let answer: () => void = () => {};
  const all = new Promise<void>((r) => { answer = r; });
  answers = async () => { await all; return way(360); };
  const smith = await phone(one), jones = await phone(one);
  const crowd = await Promise.all(Array.from({ length: 20 }, () => phone(one)));
  const id = await raise(smith);
  for (const p of crowd) await p.call(`alarms/${id}/acknowledge`);
  // Saved directly, so that one round asks for all of them.
  await alpha.pool.query('insert into positions select account_id, 0.02, 0.0717, 8, now() from acknowledgements');
  asked.length = 0;
  smith.at(0);
  await vi.waitFor(() => expect(asked).toHaveLength(20), { timeout: 3_000 });
  const c = await alpha.pool.connect();
  try {
    await c.query('begin');
    await c.query('lock table routes in access exclusive mode');
    answer();
    await pause(100);
    const t = Date.now();
    await raise(jones);
    expect(Date.now() - t).toBeLessThan(500);
  } finally {
    await c.query('rollback');
    c.release();
  }
});
