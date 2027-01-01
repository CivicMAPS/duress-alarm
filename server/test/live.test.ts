import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, expect, test, vi } from 'vitest';
import type { WebSocket } from 'ws';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { SETUP_KEYS } from '../src/readiness.ts';
import { ORIGIN, signInNew } from './adminHelpers.ts';
import { addAccount, freshDatabase } from './helpers.ts';

const PASSWORD = 'correct horse battery';
const ALL_ON = Object.fromEntries(SETUP_KEYS.map((k) => [k, true]));
let db: Database, alpha: ClientDb, one: FastifyInstance, two: FastifyInstance, hash: string, cookie: string, n = 0;
const config = testConfig({ pingMs: 100 });

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  hash = await hashPassword(PASSWORD);
  one = await buildApp(db, config);
  two = await buildApp(db, config);
  await addAccount(alpha, { role: 'administrator', email: 'admin@example.gov.au', passwordHash: hash });
  ({ cookie } = await signInNew(one, 'ALPHA', 'admin@example.gov.au', PASSWORD));
});
afterAll(() => Promise.all([one.close(), two.close()]));

const signOn = async (login: string, app = one) =>
  (await app.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: 'ALPHA', login, password: PASSWORD, appVersion: '1.0.0' } })).json().token as string;

/** What a phone is told, apart from alarms (alarmDelivery.test.ts). */
interface Phone { ws: WebSocket; got: any[]; closed: Promise<number>; send: (m: unknown) => void }
async function connect(token: string, app = one): Promise<Phone> {
  await app.ready();
  const got: any[] = [];
  let close!: (code: number) => void;
  const closed = new Promise<number>((r) => { close = r; });
  const ws = await app.injectWS('/api/officer/live', { headers: { authorization: `Bearer ${token}` } } as never, {
    // Real phones answer pings; injectWS leaves that off.
    onInit: (s) => { (s as any)._autoPong = true; s.on('message', (d) => { const m = JSON.parse(String(d)); if (!['alarms', 'positions'].includes(m.type)) got.push(m); }); s.on('close', close); },
  });
  return { ws, got, closed, send: (m) => ws.send(typeof m === 'string' ? m : JSON.stringify(m)) };
}
const readiness = (setup: object = ALL_ON, appVersion = '1.0.0') => ({ type: 'readiness', setup, appVersion });
const get = async (path: string) => (await one.inject({ url: `/api/admin/${path}`, headers: { cookie } })).json();
const row = async (number: string) => (await get(`phones?search=${number}`)).rows[0];
async function officer(): Promise<{ id: string; number: string }> {
  const number = `N${++n}`;
  return { number, id: await addAccount(alpha, { number, lastName: `NAME${n}`, passwordHash: hash }) };
}

test('a phone reports in and the administrator sees it, then sees a problem', async () => {
  const { number, id } = await officer();
  expect((await row(number)).status).toBe('signed_off');
  const phone = await connect(await signOn(number));
  await vi.waitFor(() => expect(phone.got[0]).toEqual({ type: 'hello', minAppVersion: '0.0.0' }));
  expect(await row(number)).toMatchObject({ status: 'not_ready', problems: [...SETUP_KEYS] });
  phone.send(readiness());
  await vi.waitFor(() => expect(phone.got[1]).toMatchObject({ type: 'heard', at: expect.any(String) }));
  const seen = await row(number);
  expect(seen).toEqual({ id, lastName: `NAME${n}`, number, status: 'ready', problems: [], heardAt: expect.any(String), appVersion: '1.0.0' });
  phone.send(readiness({ ...ALL_ON, overlay: false }));
  await vi.waitFor(async () => expect(await row(number)).toMatchObject({ status: 'not_ready', problems: ['overlay'] }));
  expect(await get(`phones/${id}`)).toMatchObject({ number, problems: ['overlay'], disabled: false, email: expect.any(String) });
  phone.ws.terminate();
});

test('a sleeping phone that still answers pings counts as heard', async () => {
  const { number, id } = await officer();
  const phone = await connect(await signOn(number));
  phone.send(readiness());
  await vi.waitFor(async () => expect((await row(number)).status).toBe('ready'));
  // Its two-minute report timer stops while the phone sleeps.
  await alpha.pool.query(`update readiness set heard_at = now() - interval '10 minutes' where session_id = (select id from sessions where account_id = $1)`, [id]);
  await vi.waitFor(async () => expect((await row(number)).status).toBe('ready'));
  phone.ws.terminate();
});

test('only a signed-on officer can connect', async () => {
  await expect(connect('nonsense')).rejects.toThrow('401');
});

test('a replaced phone is told, even when it is connected to the other server', async () => {
  const { number } = await officer();
  const phone = await connect(await signOn(number), two);
  await signOn(number, one);
  expect(await phone.closed).toBe(4001);
  expect(phone.got.at(-1)).toMatchObject({ type: 'signed_off', reason: 'replaced', at: expect.any(String) });
});

test('a disabled officer is disconnected', async () => {
  const { number, id } = await officer();
  const phone = await connect(await signOn(number), two);
  await one.inject({ method: 'PATCH', url: `/api/admin/accounts/${id}`, headers: { cookie, origin: ORIGIN }, payload: { disabled: true } });
  expect(await phone.closed).toBe(4001);
  expect(phone.got.at(-1).reason).toBe('disabled');
});

test('a change made while notices were not arriving is still noticed', async () => {
  const { number, id } = await officer();
  const phone = await connect(await signOn(number), two);
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'reset' where account_id = $1", [id]);
  await db.control.query("select pg_terminate_backend(pid) from pg_stat_activity where application_name = 'duress-listen' and datname = current_database()");
  expect(await phone.closed).toBe(4001);
  expect(phone.got.at(-1).reason).toBe('reset');
});

test('phones hear about a new minimum version', async () => {
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where role = 'officer' and ended_at is null");
  const { number } = await officer();
  const phone = await connect(await signOn(number), two);
  phone.send(readiness());
  await vi.waitFor(async () => expect((await row(number)).status).toBe('ready'));
  expect(await get('phones/below?version=2.0.0')).toEqual({ count: 1 });
  const put = (minAppVersion: string) => one.inject({ method: 'PUT', url: '/api/admin/settings', headers: { cookie, origin: ORIGIN }, payload: { minAppVersion } });
  await put('2.0.0');
  await vi.waitFor(() => expect(phone.got.at(-1)).toEqual({ type: 'settings', minAppVersion: '2.0.0' }));
  expect((await row(number)).problems).toEqual(['appVersion']);
  await put('0.0.0');
  phone.ws.terminate();
});

test.each([['not JSON', 'x{'], ['the wrong shape', { type: 'readiness', setup: { overlay: 'yes' }, appVersion: '1.0.0' }], ['an unknown kind', { type: 'raise' }]])(
  '%s closes the connection', async (_n, message) => {
    const phone = await connect(await signOn((await officer()).number));
    phone.send(message);
    expect(await phone.closed).toBe(1008);
  });

test('a huge message closes the connection', async () => {
  const phone = await connect(await signOn((await officer()).number));
  phone.send('x'.repeat(5_000));
  expect(await phone.closed).toBe(1009);
});

test('a newer app may report settings this server does not know', async () => {
  const { number } = await officer();
  const phone = await connect(await signOn(number));
  phone.send(readiness({ ...ALL_ON, somethingNew: false }));
  await vi.waitFor(async () => expect((await row(number)).status).toBe('ready'));
  phone.ws.terminate();
});

test('a phone that stops answering is dropped', async () => {
  const phone = await connect(await signOn((await officer()).number));
  (phone.ws as any)._autoPong = false;
  expect(await phone.closed).toBe(1006);
});

test('a phone can reconnect after the server is replaced', async () => {
  const token = await signOn((await officer()).number);
  const old = await buildApp(db, config);
  const phone = await connect(token, old);
  await old.close();
  expect(await phone.closed).not.toBe(4001);
  const again = await connect(token);
  await vi.waitFor(() => expect(again.got[0].type).toBe('hello'));
  again.ws.terminate();
});

test('the list puts problems first, counts everyone and has pages', async () => {
  for (let i = 0; i < 26; i++) await officer();
  const page = await get('phones');
  expect(page.rows).toHaveLength(25);
  expect(page.total).toBeGreaterThan(26);
  const order = ['not_ready', 'not_heard', 'ready', 'signed_off', 'disabled'];
  const all = [...page.rows, ...(await get('phones?page=2')).rows].map((r: any) => order.indexOf(r.status));
  expect(all).toEqual([...all].sort((a, b) => a - b));
  expect(Object.values(page.counts as Record<string, number>).reduce((a, b) => a + b)).toBe(page.total);
  expect(JSON.stringify(page)).not.toContain('@');
  expect((await get('phones?search=name1')).rows.length).toBeGreaterThan(1);
  expect((await get('phones?search=%25')).rows).toEqual([]);
});

test('trouble with the database does not pile up listening connections', async () => {
  const phone = await connect(await signOn((await officer()).number));
  const listeners = async () => (await db.control.query("select pid from pg_stat_activity where application_name = 'duress-listen' and datname = current_database()")).rows;
  await alpha.pool.query('alter table sessions rename to sessions_away');
  await db.control.query("select pg_terminate_backend(pid) from pg_stat_activity where application_name = 'duress-listen' and datname = current_database()");
  await new Promise((r) => setTimeout(r, 2_000));
  const during = (await listeners()).length;
  await alpha.pool.query('alter table sessions_away rename to sessions');
  expect(during).toBeLessThanOrEqual(2); // One for each server copy.
  await vi.waitFor(async () => expect(await listeners()).toHaveLength(2), { timeout: 8_000 });
  phone.ws.terminate();
});
