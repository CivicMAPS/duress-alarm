import { randomUUID } from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, expect, test, vi } from 'vitest';
import type { WebSocket } from 'ws';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { addAccount, freshDatabase } from './helpers.ts';

const PASSWORD = 'correct horse battery';
let db: Database, alpha: ClientDb, beta: ClientDb, one: FastifyInstance, two: FastifyInstance, hash: string, n = 0;
const logged: string[] = [];
const config = testConfig({ pingMs: 100, log: (line) => logged.push(line) });

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  beta = await db.forClient((await createClient(db, { code: 'BETA', name: 'Beta', timeZone: 'Australia/Brisbane' })).id);
  hash = await hashPassword(PASSWORD);
  one = await buildApp(db, config);
  two = await buildApp(db, config);
});
afterAll(() => Promise.all([one.close(), two.close()]));

interface Phone { token: string; name: string; number: string; ws: WebSocket; lists: any[]; last: () => any; call: (path: string, payload?: object, app?: FastifyInstance) => Promise<{ status: number; body: any }> }

async function phone(app = one, client = alpha): Promise<Phone> {
  const number = `N${++n}`, name = `SECRETNAME${n}`;
  await addAccount(client, { number, lastName: name, passwordHash: hash });
  const r = await app.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: client.client.code, login: number, password: PASSWORD, appVersion: '1.0.0' } });
  return connect({ token: r.json().token, name, number }, app);
}
async function connect(who: { token: string; name: string; number: string }, app = one): Promise<Phone> {
  await app.ready();
  const headers = { authorization: `Bearer ${who.token}` };
  const lists: any[] = [];
  const ws = await app.injectWS('/api/officer/live', { headers } as never, {
    onInit: (s) => { (s as any)._autoPong = true; s.on('message', (d) => { const m = JSON.parse(String(d)); if (m.type === 'alarms') lists.push(m); }); },
  });
  await vi.waitFor(() => expect(lists.length).toBeGreaterThan(0));
  const call: Phone['call'] = async (path, payload = {}, by = app) => {
    const r = await by.inject({ method: 'POST', url: `/api/officer/${path}`, payload, headers });
    return { status: r.statusCode, body: r.body ? r.json() : null };
  };
  return { ...who, ws, lists, last: () => lists.at(-1), call };
}
const sees = (p: Phone, want: object) => vi.waitFor(() => expect(p.last().alarms).toEqual(expect.arrayContaining([expect.objectContaining(want)])), { timeout: 5_000 });
const cutListeners = () => db.control.query("select pg_terminate_backend(pid) from pg_stat_activity where application_name = 'duress-listen' and datname = current_database()");

test('an alarm reaches phones on both servers, and answers come back', async () => {
  const smith = await phone(one), jones = await phone(two), stranger = await phone(one, beta);
  const phoneId = randomUUID();
  const { status, body } = await smith.call('alarms', { phoneId, by: 'button' });
  expect(status).toBe(200);
  expect(body).toMatchObject({ revision: expect.any(Number), alarm: { lastName: smith.name, phoneId, endedAt: null, otherPhones: expect.any(Number) } });
  await sees(jones, { id: body.alarm.id, phoneId: null, responding: false });
  await sees(smith, { id: body.alarm.id, phoneId });

  expect((await jones.call(`alarms/${body.alarm.id}/acknowledge`)).body.alarm.responding).toBe(true);
  await sees(smith, { responders: [{ lastName: jones.name, number: jones.number, at: expect.any(String) }] });
  expect((await smith.call(`alarms/${body.alarm.id}/acknowledge`))).toMatchObject({ status: 409, body: { error: 'own_alarm' } });

  expect((await smith.call('alarms/cancel', { phoneId, outcome: 'false_alarm' })).body.alarm.outcome).toBe('false_alarm');
  await sees(jones, { id: body.alarm.id, outcome: 'false_alarm', endedBy: smith.name });
  expect(stranger.lists.every((l) => l.alarms.length === 0)).toBe(true);
});

test('a phone that connects late is told at once, and for an hour after the end', async () => {
  const smith = await phone(), phoneId = randomUUID();
  const { body } = await smith.call('alarms', { phoneId, by: 'volume' });
  const late = await phone(two);
  expect(late.lists[0].alarms).toEqual(expect.arrayContaining([expect.objectContaining({ id: body.alarm.id, endedAt: null })]));
  await smith.call('alarms/cancel', { phoneId, outcome: 'threat_resolved' });
  expect((await phone()).lists[0].alarms).toEqual(expect.arrayContaining([expect.objectContaining({ id: body.alarm.id, outcome: 'threat_resolved' })]));
  await alpha.pool.query("update alarms set ended_at = now() - interval '61 minutes' where ended_at is not null");
  expect((await phone()).lists[0].alarms).toEqual([]);
});

test('each report from a phone is answered with the current list', async () => {
  const smith = await phone();
  const before = smith.lists.length;
  smith.ws.send(JSON.stringify({ type: 'readiness', setup: {}, appVersion: '1.0.0' }));
  await vi.waitFor(() => expect(smith.lists.length).toBe(before + 1));
});

test('an alarm raised while the servers could not hear each other still arrives', async () => {
  const smith = await phone(one), jones = await phone(two);
  await cutListeners();
  const { body } = await smith.call('alarms', { phoneId: randomUUID(), by: 'button' });
  await sees(jones, { id: body.alarm.id });
});

test('an alarm still arrives after the list could not be read', async () => {
  const smith = await phone(one), jones = await phone(two);
  await alpha.pool.query('alter table acknowledgements rename to away');
  await db.control.query('select pg_notify($1, $2)', ['duress', JSON.stringify({ kind: 'alarms', clientId: alpha.client.id })]);
  await new Promise((r) => setTimeout(r, 700));
  const seen = jones.lists.length;
  await alpha.pool.query('alter table away rename to acknowledgements');
  await vi.waitFor(() => expect(jones.lists.length).toBeGreaterThan(seen), { timeout: 3_000 });
  smith.ws.terminate();
});

test('many changes at once leave every phone with the newest list last', async () => {
  const phones = await Promise.all(Array.from({ length: 10 }, (_, i) => phone(i % 2 ? one : two)));
  await Promise.all(phones.map((p) => p.call('alarms', { phoneId: randomUUID(), by: 'button' })));
  const { rows } = await alpha.pool.query('select revision::int as r from alarm_state');
  for (const p of phones) {
    await vi.waitFor(() => expect(p.last().revision).toBe(rows[0].r));
    const order = p.lists.map((l) => l.revision);
    expect(order).toEqual([...order].sort((a, b) => a - b));
  }
});

test('nobody can sign off during their own alarm', async () => {
  const smith = await phone(), phoneId = randomUUID();
  await smith.call('alarms', { phoneId, by: 'button' });
  expect(await smith.call('sign-off')).toMatchObject({ status: 409, body: { error: 'own_alarm' } });
  await smith.call('alarms/cancel', { phoneId, outcome: 'false_alarm' });
  expect((await smith.call('sign-off')).status).toBe(204);
  expect(await smith.call('alarms', { phoneId: randomUUID(), by: 'button' })).toMatchObject({ status: 401, body: { error: 'signed_off' } });
  expect((await smith.call('sign-off')).status).toBe(204);
});

test('an odd request still raises an alarm', async () => {
  for (const payload of [{}, { phoneId: 'odd', by: 'shouting', extra: true }]) {
    expect((await (await phone()).call('alarms', payload))).toMatchObject({ status: 200, body: { alarm: { endedAt: null } } });
  }
});

test('the log never says who', async () => {
  const ids = (await alpha.pool.query('select id, phone_id from alarms')).rows.flatMap((r) => [r.id, r.phone_id]);
  expect(ids.length).toBeGreaterThan(10);
  expect(logged.some((l) => l.includes('/api/officer/alarms'))).toBe(true);
  for (const secret of ['SECRETNAME', ...ids]) expect(logged.filter((l) => l.includes(secret))).toEqual([]);
});
