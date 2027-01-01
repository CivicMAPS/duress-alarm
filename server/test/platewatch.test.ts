import { randomUUID } from 'node:crypto';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { setLink } from '../src/platewatch.ts';
import { ORIGIN, post, signInNew } from './adminHelpers.ts';
import { addAccount, freshDatabase } from './helpers.ts';

/** PlateWatch as its server/duressLink.ts answers, kept in memory. */
interface Code1 { id: string; officerNumber: string; officerName: string | null; raisedAt: number; alarm: string | null; status: string; outcome?: string; closedBy?: string; position?: unknown }
const pw = { code1s: [] as Code1[], bodies: [] as any[], keys: new Set<string>(), mode: 'ok' as 'ok' | 'down' | 'refuse' | 'silent', lose: 0 };
function answer(b: any) {
  for (const e of b.ended) for (const c of pw.code1s) if (c.status === 'active' && c.officerNumber === e.officerNumber && (e.alerts.includes(c.id) || c.alarm === e.id)) Object.assign(c, { status: e.status, outcome: e.outcome, closedBy: e.by });
  const linked: { alarm: string; alert: string }[] = [];
  for (const a of b.alarms) {
    if (!a.alerts.length) {
      let c = pw.code1s.find((x) => x.alarm === a.id) ?? pw.code1s.find((x) => x.status === 'active' && x.officerNumber === a.officerNumber);
      if (!c) pw.code1s.push(c = { id: a.id, officerNumber: a.officerNumber, officerName: a.officerName, raisedAt: a.raisedAt, alarm: a.id, status: 'active' });
      linked.push({ alarm: a.id, alert: c.id });
    }
    for (const c of pw.code1s) if (a.alerts.includes(c.id) || linked.some((l) => l.alarm === a.id && l.alert === c.id)) Object.assign(c, { alarm: a.id, position: a.position });
  }
  const asked = [...b.alarms.flatMap((a: any) => a.alerts), ...linked.map((l) => l.alert)];
  return {
    linked, failed: 0, open: pw.code1s.filter((c) => c.status === 'active'),
    closed: pw.code1s.filter((c) => c.status !== 'active' && asked.includes(c.id)).map((c) => ({ id: c.id, status: c.status, outcome: c.outcome ?? null, closedBy: c.closedBy ?? null })),
  };
}

const PASSWORD = 'correct horse battery';
let db: Database, c: ClientDb, one: FastifyInstance, two: FastifyInstance, server: Server, url: string, hash: string, cookie: string, n = 0;
const config = testConfig({ linkMs: 50, linkTimeoutMs: 300 });

beforeAll(async () => {
  server = createServer((req, res) => {
    let text = '';
    req.on('data', (d) => { text += d; });
    req.on('end', () => {
      if (pw.mode === 'silent') return;
      if (pw.mode === 'down') return res.writeHead(503).end('{}');
      if (pw.mode === 'refuse') return res.writeHead(401).end('{}');
      pw.keys.add(req.headers.authorization ?? '');
      const body = JSON.parse(text);
      pw.bodies.push(body);
      const out = answer(body);
      if (pw.lose > 0 && pw.lose--) return req.socket.destroy();
      res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify(out));
    });
  });
  await new Promise<void>((r) => { server.listen(0, '127.0.0.1', r); });
  url = `http://127.0.0.1:${(server.address() as AddressInfo).port}/api/duress-link/com/parking`;
  ({ db } = await freshDatabase());
  c = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  hash = await hashPassword(PASSWORD);
  one = await buildApp(db, config);
  two = await buildApp(db, config);
  await Promise.all([one.ready(), two.ready()]);
  await addAccount(c, { role: 'administrator', email: 'admin@example.gov.au', passwordHash: hash });
  ({ cookie } = await signInNew(one, 'ALPHA', 'admin@example.gov.au', PASSWORD));
});
afterAll(async () => {
  await Promise.all([one.close(), two.close()]);
  server.closeAllConnections();
  await new Promise((r) => { server.close(r); });
});

const admin = async (method: 'GET' | 'PUT' | 'POST', path: string, payload?: object) => {
  const r = await one.inject({ method, url: `/api/admin/${path}`, ...(payload ? { payload } : {}), headers: { cookie, origin: ORIGIN } });
  return { status: r.statusCode, body: r.body ? r.json() : null };
};
const turn = (on: boolean) => admin('PUT', 'platewatch', { on });
const licence = (on: boolean) => db.control.query('update clients set licensed_platewatch = $1', [on]);

beforeEach(async () => {
  // Whatever the last test still had under way comes to nothing first.
  Object.assign(pw, { mode: 'down', code1s: [] });
  await c.pool.query('delete from platewatch_link');
  const shared = async () => (await c.pool.query('select count(*) from platewatch_alerts')).rows[0].count;
  for (let was = ''; was !== await shared();) {
    was = await shared();
    await new Promise((r) => { setTimeout(r, 100); });
  }
  await c.pool.query('truncate alarms, acknowledgements, positions cascade');
  Object.assign(pw, { mode: 'ok', code1s: [], bodies: [], lose: 0 });
  await licence(true);
  await setLink(c, config.secretKey, url, 'k'.repeat(43));
  expect((await turn(true)).status).toBe(204);
});

async function officer() {
  const number = String(4000 + ++n);
  const id = await addAccount(c, { number, lastName: `TEST${n}`, passwordHash: hash });
  const r = await one.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: 'ALPHA', login: number, password: PASSWORD, appVersion: '1.0.0' } });
  const headers = { authorization: `Bearer ${r.json().token}` };
  const call = async (path: string, payload: object = {}) => (await one.inject({ method: 'POST', url: `/api/officer/${path}`, payload, headers })).json();
  return { id, number, call, press: async () => (await call('alarms', { phoneId: randomUUID(), by: 'button' })).alarm.id as string };
}
const until = (check: () => unknown) => vi.waitFor(check, { timeout: 5_000, interval: 20 });
const alarms = async () => (await c.pool.query('select * from alarms order by raised_at')).rows;
const sosInPlateWatch = (officerNumber: string): Code1 => {
  const made = { id: randomUUID(), officerNumber, officerName: 'TEST', raisedAt: Date.now(), alarm: null, status: 'active' };
  pw.code1s.push(made);
  return made;
};
const settled = () => new Promise((r) => { setTimeout(r, 300); });

test('an alarm is raised in PlateWatch once, and its end closes it there', async () => {
  const o = await officer();
  const phoneId = randomUUID();
  const { alarm } = await o.call('alarms', { phoneId, by: 'button' });
  await until(() => expect(pw.code1s).toMatchObject([{ id: alarm.id, officerNumber: o.number, status: 'active' }]));
  expect([...pw.keys]).toEqual([`Bearer ${'k'.repeat(43)}`]);
  await o.call('alarms/cancel', { phoneId, outcome: 'false_alarm' });
  await until(() => expect(pw.code1s).toMatchObject([{ status: 'cancelled', outcome: 'False alarm' }]));
  await settled();
  expect(pw.code1s).toHaveLength(1);
  expect(await alarms()).toHaveLength(1);
});

test('the newest position goes with an active alarm, and nothing of it after the end', async () => {
  const o = await officer();
  await o.press();
  await c.pool.query('insert into positions (account_id, lat, lon, accuracy, taken_at) values ($1, 0.001, 0.002, 8, now())', [o.id]);
  await until(() => expect(pw.code1s[0]?.position).toMatchObject({ lat: 0.001, lng: 0.002, accuracyM: 8, at: expect.any(Number) }));
  await admin('POST', `alarms/${pw.code1s[0]!.id}/close`, { note: 'Checked by radio' });
  await until(() => expect(pw.code1s[0]!.status).toBe('cleared'));
  pw.bodies.length = 0;
  await until(() => expect(pw.bodies.length).toBeGreaterThan(2));
  expect(JSON.stringify(pw.bodies)).not.toContain('0.001');
});

test('with PlateWatch away an alarm is as quick as ever, and arrives when it is back', async () => {
  pw.mode = 'silent';
  await settled();
  const o = await officer();
  const t = Date.now();
  const id = await o.press();
  expect(Date.now() - t).toBeLessThan(200);
  await settled();
  expect(pw.code1s).toEqual([]);
  pw.mode = 'ok';
  await until(() => expect(pw.code1s).toMatchObject([{ id, status: 'active' }]));
});

test('an alarm that ended while PlateWatch was away still ends there', async () => {
  const o = await officer();
  const phoneId = randomUUID();
  await o.call('alarms', { phoneId, by: 'button' });
  await until(() => expect(pw.code1s).toHaveLength(1));
  pw.mode = 'down';
  await o.call('alarms/cancel', { phoneId, outcome: 'threat_resolved' });
  await settled();
  expect(pw.code1s[0]!.status).toBe('active');
  pw.mode = 'ok';
  await until(() => expect(pw.code1s[0]).toMatchObject({ status: 'cleared', outcome: 'Threat resolved' }));
  await settled();
  expect(await alarms()).toHaveLength(1);
});

test('pressed in both apps and ended here before PlateWatch heard of it, it ends there and does not come back', async () => {
  pw.mode = 'down';
  await settled();
  const o = await officer(), unseen = await officer();
  const phoneId = randomUUID();
  const mine = [sosInPlateWatch(o.number), sosInPlateWatch(unseen.number)];
  await o.call('alarms', { phoneId, by: 'volume' });
  await o.call('alarms/cancel', { phoneId, outcome: 'false_alarm' });
  // Cancelled before the press itself reached this server.
  await unseen.call('alarms/cancel', { phoneId: randomUUID(), outcome: 'false_alarm' });
  const before = await alarms();
  pw.mode = 'ok';
  await until(() => expect(mine).toMatchObject([{ status: 'cancelled' }, { status: 'cancelled' }]));
  await settled();
  expect(await alarms()).toEqual(before);
});

test('a Code 1 pressed in PlateWatch after an alarm ended here is a new alarm', async () => {
  pw.mode = 'down';
  await settled();
  const o = await officer();
  const phoneId = randomUUID();
  await o.call('alarms', { phoneId, by: 'button' });
  await o.call('alarms/cancel', { phoneId, outcome: 'false_alarm' });
  await new Promise((r) => { setTimeout(r, 20); });
  const mine = sosInPlateWatch(o.number);
  pw.mode = 'ok';
  await until(async () => expect(await alarms()).toMatchObject([{ outcome: 'false_alarm' }, { raised_by: 'platewatch', ended_at: null }]));
  await settled();
  expect(mine.status).toBe('active');
});

test('a Code 1 heard of late keeps the time it was raised', async () => {
  const o = await officer();
  const raisedAt = Date.now() - 3_600_000;
  Object.assign(sosInPlateWatch(o.number), { raisedAt });
  await until(async () => expect(await alarms()).toMatchObject([{ raised_at: new Date(raisedAt) }]));
  // A phone with its clock ahead does not make an alarm that starts in the future.
  const ahead = await officer();
  Object.assign(sosInPlateWatch(ahead.number), { raisedAt: Date.now() + 3_600_000 });
  await until(async () => expect(await alarms()).toHaveLength(2));
  expect((await alarms())[1].raised_at.getTime()).toBeLessThanOrEqual(Date.now());
});

test('an alarm already active when the link is switched on is shared, even if it ends at once', async () => {
  await turn(false);
  const o = await officer();
  const phoneId = randomUUID();
  await o.call('alarms', { phoneId, by: 'button' });
  // Neither server can talk to PlateWatch until the alarm has ended.
  await c.pool.query("update platewatch_link set held_by = gen_random_uuid(), held_until = now() + interval '1 hour'");
  expect((await turn(true)).status).toBe(204);
  const mine = sosInPlateWatch(o.number);
  await o.call('alarms/cancel', { phoneId, outcome: 'threat_resolved' });
  await c.pool.query('update platewatch_link set held_until = now()');
  await until(() => expect(mine.status).toBe('cleared'));
  await settled();
  expect(await alarms()).toHaveLength(1);
});

test('more alarms than fit in one exchange all reach PlateWatch', async () => {
  const { rows } = await c.pool.query(
    `insert into accounts (role, officer_number, last_name, email, password_hash) select 'officer', 'M' || i, 'MANY', 'm' || i || '@example.gov.au', 'x' from generate_series(1, 230) i returning id`);
  await c.pool.query("insert into alarms (account_id, phone_id, raised_by) select id, gen_random_uuid(), 'button' from unnest($1::uuid[]) id", [rows.map((r) => r.id)]);
  await until(() => expect(new Set(pw.code1s.map((x) => x.alarm)).size).toBe(230));
  // And all of them stay fresh.
  pw.bodies.length = 0;
  await until(() => expect(new Set(pw.bodies.flatMap((b) => b.alarms.map((a: any) => a.id))).size).toBe(230));
});

test('a Code 1 from PlateWatch raises one alarm here, with two servers listening', async () => {
  const o = await officer(), other = await officer();
  sosInPlateWatch(o.number);
  await until(async () => expect(await alarms()).toMatchObject([{ account_id: o.id, raised_by: 'platewatch', ended_at: null }]));
  await settled();
  const all = await alarms();
  expect(all).toHaveLength(1);
  expect(pw.code1s).toMatchObject([{ alarm: all[0].id }]);
  // Acknowledged here: PlateWatch goes quiet on that officer's phone.
  await other.call(`alarms/${all[0].id}/acknowledge`);
  await until(() => expect(pw.bodies.at(-1).received).toEqual([{ alert: pw.code1s[0]!.id, officerNumber: other.number }]));
});

test('pressed in both apps at once, it is one alarm, and dispatch closing it ends it here', async () => {
  const o = await officer();
  const mine = sosInPlateWatch(o.number);
  const id = await o.press();
  await until(() => expect(mine.alarm).toBe(id));
  expect(pw.code1s).toHaveLength(1);
  Object.assign(mine, { status: 'cleared', outcome: 'Officer safe', closedBy: 'Dispatch Test' });
  await until(async () => expect(await alarms()).toMatchObject([{ id, outcome: 'closed_in_platewatch', note: 'Officer safe (Dispatch Test)', ended_by: null }]));
  expect((await admin('GET', 'records')).body.rows[0]).toMatchObject({ outcome: 'closed_in_platewatch', endedBy: 'PlateWatch' });
  await settled();
  expect(await alarms()).toHaveLength(1);
});

test('phones read a closing in PlateWatch as one they know', async () => {
  const o = await officer(), other = await officer();
  const phoneId = randomUUID();
  const { alarm } = await o.call('alarms', { phoneId, by: 'button' });
  await until(() => expect(pw.code1s).toHaveLength(1));
  Object.assign(pw.code1s[0]!, { status: 'cleared', outcome: 'Officer safe', closedBy: 'Dispatch Test' });
  await until(async () => expect((await alarms())[0].ended_at).not.toBeNull());
  expect((await other.call(`alarms/${alarm.id}/acknowledge`)).alarm).toMatchObject({ outcome: 'closed_by_administrator', endedBy: 'administrator' });
  expect((await o.call('alarms/cancel', { phoneId, outcome: 'false_alarm' })).alarm).toMatchObject({ outcome: 'closed_by_administrator', endedBy: 'administrator' });
});

test('a lost answer makes no second alarm on either side', async () => {
  pw.lose = 2;
  const o = await officer();
  await o.press();
  await until(async () => expect((await c.pool.query('select 1 from platewatch_alerts')).rowCount).toBe(1));
  await settled();
  expect(pw.code1s).toHaveLength(1);
  expect(await alarms()).toHaveLength(1);
});

test('an officer number unknown here warns administrators', async () => {
  const stranger = sosInPlateWatch('9999');
  await until(async () => expect((await admin('GET', 'alarms')).body.platewatch).toEqual({ late: false, unknown: ['9999'] }));
  expect(await alarms()).toEqual([]);
  stranger.status = 'cleared';
  await until(async () => expect((await admin('GET', 'alarms')).body.platewatch).toEqual({ late: false, unknown: [] }));
});

test('no answer for 30 seconds warns administrators', async () => {
  pw.mode = 'down';
  await settled();
  expect((await admin('GET', 'alarms')).body.platewatch).toMatchObject({ late: false });
  await c.pool.query("update platewatch_link set heard_at = now() - interval '31 seconds'");
  expect((await admin('GET', 'alarms')).body.platewatch).toMatchObject({ late: true });
});

test('switched off during an alarm, that alarm is still ended in both, and no other is shared', async () => {
  const o = await officer(), later = await officer();
  const phoneId = randomUUID();
  await o.call('alarms', { phoneId, by: 'button' });
  await until(() => expect(pw.code1s).toHaveLength(1));
  expect((await turn(false)).status).toBe(204);
  await later.press();
  sosInPlateWatch(later.number);
  await o.call('alarms/cancel', { phoneId, outcome: 'threat_resolved' });
  await until(() => expect(pw.code1s[0]!.status).toBe('cleared'));
  await settled();
  expect(pw.code1s.map((x) => x.alarm)).toEqual([expect.any(String), null]);
  const sent = pw.bodies.length;
  await settled();
  expect(pw.bodies).toHaveLength(sent);
  expect((await admin('GET', 'alarms')).body.platewatch).toBeNull();
});

test('the switch needs the licence, the key and an answer from PlateWatch', async () => {
  await turn(false);
  expect((await admin('GET', 'settings')).body).toMatchObject({ licensedPlateWatch: true, platewatch: { setUp: true, on: false } });
  pw.mode = 'refuse';
  expect(await turn(true)).toMatchObject({ status: 409, body: { error: 'link_refused' } });
  pw.mode = 'silent';
  expect(await turn(true)).toMatchObject({ status: 409, body: { error: 'link_unreachable' } });
  pw.mode = 'ok';
  await licence(false);
  expect(await turn(true)).toMatchObject({ status: 409, body: { error: 'not_licensed' } });
  await licence(true);
  await c.pool.query('delete from platewatch_link');
  expect(await turn(true)).toMatchObject({ status: 409, body: { error: 'link_not_set_up' } });
  expect((await admin('GET', 'settings')).body.platewatch).toEqual({ setUp: false, on: false });
});
