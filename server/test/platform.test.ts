import { randomUUID } from 'node:crypto';
import type { Server } from 'node:http';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig, type Config } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { setLink } from '../src/linkControl.ts';
import { ORIGIN, signInNew } from './adminHelpers.ts';
import { addressOf, pw, SETUP_KEY, sha256, startPlateWatch } from './fakePlateWatch.ts';
import { addAccount, freshDatabase } from './helpers.ts';

const PASSWORD = 'correct horse battery', PLATFORM_KEY = 'platform-key-'.padEnd(43, 'y');
const operator = { id: 'op-1', name: 'Sam Operator' }, reason = 'Licence ended';
const PARKING = { council: 'com', branch: 'parking' };
let db: Database, c: ClientDb, apps: FastifyInstance[], server: Server, config: Config, hash: string, cookie: string, n = 0;

beforeAll(async () => {
  server = await startPlateWatch();
  config = testConfig({ linkMs: 50, linkTimeoutMs: 300, linkSettleMs: 400, plateWatchUrl: addressOf(server), plateWatchSetupKey: SETUP_KEY, platformKeySha256: sha256(PLATFORM_KEY) });
  ({ db } = await freshDatabase());
  hash = await hashPassword(PASSWORD);
});
afterAll(async () => {
  await Promise.all(apps.map((a) => a.close()));
  server.closeAllConnections();
  await new Promise((r) => { server.close(r); });
});
const start = async (change: Partial<Config> = {}) => {
  const app = await buildApp(db, { ...config, ...change });
  await app.ready();
  return app;
};
const restart = async (change?: Partial<Config>) => {
  await Promise.all(apps.map((a) => a.close()));
  // The link stays held by a stopped server for 10 seconds, counted from the last thing it was doing.
  await settled(400);
  await c.pool.query('update platewatch_link set held_until = now()');
  apps = [await start(change), await start(change)];
};
// Each test has its own client, and two servers.
beforeEach(async () => {
  await Promise.all((apps ?? []).map((a) => a.close()));
  // A request the last servers still had under way would take this test's answers.
  await settled(400);
  // Nor does a link that it left half made go on in this one.
  await c?.pool.query('delete from platewatch_link');
  await db.control.query("update clients set code = 'OLD' || upper(left(id::text, 8)) where code = 'ALPHA'");
  c = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  Object.assign(pw, { mode: 'ok', code1s: [], bodies: [], lose: 0, hash: null, next: [], calls: [], during: null });
  apps = [await start(), await start()];
  await addAccount(c, { role: 'administrator', email: 'admin@example.gov.au', passwordHash: hash });
  ({ cookie } = await signInNew(apps[0]!, 'ALPHA', 'admin@example.gov.au', PASSWORD));
});

async function ask(method: 'GET' | 'POST', path = '', payload?: object, app = apps[0]!, key = PLATFORM_KEY) {
  const r = await app.inject({ method, url: `/api/platform/clients${path}`, ...(payload ? { payload } : {}), headers: { authorization: `Bearer ${key}` } });
  return { status: r.statusCode, body: r.json() };
}
const read = async () => (await ask('GET', `/${c.client.id}`)).body.link;
const link = (to: object = PARKING, app?: FastifyInstance) => ask('POST', `/${c.client.id}/link`, { ...to, operator, reason: 'New licence' }, app);
const unlink = (linkId: string) => ask('POST', `/${c.client.id}/unlink`, { linkId, operator, reason });
const turn = (on: boolean) => apps[0]!.inject({ method: 'PUT', url: '/api/admin/platewatch', payload: { on }, headers: { cookie, origin: ORIGIN } });
const until = (check: () => unknown) => vi.waitFor(check, { timeout: 5_000, interval: 20 });
const settled = (ms = 300) => new Promise((r) => { setTimeout(r, ms); });
const ended = () => until(async () => expect(await read()).toMatchObject({ state: 'not_linked', linkId: null }));
const keys = async () => (await c.pool.query('select key_sealed from platewatch_link')).rowCount;
const puts = () => pw.calls.filter((x) => x.method === 'PUT');
const NOT_LINKED = { state: 'not_linked', linkId: null, council: null, branch: null, since: null, sharing: false, lastContactAt: null, waitingFor: null, openSharedAlarms: 0, problem: null };

async function officer() {
  const number = String(5000 + ++n), phoneId = randomUUID();
  await addAccount(c, { number, lastName: `TEST${n}`, passwordHash: hash });
  const r = await apps[0]!.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: 'ALPHA', login: number, password: PASSWORD, appVersion: '1.0.0' } });
  const headers = { authorization: `Bearer ${r.json().token}` };
  const call = async (path: string, payload: object) => (await apps[0]!.inject({ method: 'POST', url: `/api/officer/${path}`, payload, headers })).json();
  return { number, headers, press: async () => (await call('alarms', { phoneId, by: 'button' })).alarm.id as string, end: () => call('alarms/cancel', { phoneId, outcome: 'false_alarm' }) };
}

test('linking gives PlateWatch the hash of a new key, and sharing waits for the administrator', async () => {
  expect((await ask('GET', `/${c.client.id}`)).body).toEqual({ client: { id: c.client.id, code: 'ALPHA', name: 'Alpha', status: 'active' }, link: NOT_LINKED });
  const { status, body } = await link();
  expect(status).toBe(200);
  expect(body.link).toEqual({ ...NOT_LINKED, state: 'linked', ...PARKING, linkId: expect.any(String), since: expect.any(String) });
  expect(pw.calls).toEqual([{ method: 'PUT', auth: SETUP_KEY, body: { keySha256: pw.hash } }]);
  expect((await turn(true)).statusCode).toBe(204);
  await until(async () => expect(await read()).toMatchObject({ sharing: true, lastContactAt: expect.any(String), openSharedAlarms: 0 }));
  const o = await officer();
  await o.press();
  await until(() => expect(pw.code1s).toMatchObject([{ officerNumber: o.number }]));
  expect(await read()).toMatchObject({ openSharedAlarms: 1 });
  // Asked again, it is the same link.
  expect((await link()).body.link).toMatchObject({ linkId: body.link.linkId, state: 'linked', sharing: true });
  expect(puts()).toHaveLength(1);
});

test('unlinked during an alarm, that alarm is shared to its end, a new one is not, and only then the keys go', async () => {
  const { linkId } = (await link()).body.link;
  await turn(true);
  const o = await officer(), later = await officer();
  const id = await o.press();
  await until(() => expect(pw.code1s).toHaveLength(1));
  const { body } = await unlink(linkId);
  expect(body.link).toMatchObject({ state: 'unlinking', sharing: false, waitingFor: 'shared_alarm', openSharedAlarms: 1 });
  await later.press();
  const sent = pw.bodies.length;
  await until(() => expect(pw.bodies.length).toBeGreaterThan(sent + 1));
  expect(pw.bodies.at(-1).alarms).toMatchObject([{ id }]);
  expect((await turn(true)).json()).toEqual({ error: 'not_licensed' });
  expect(await link()).toMatchObject({ status: 409, body: { error: 'unlinking' } });
  expect(pw.calls.filter((x) => x.method === 'DELETE')).toEqual([]);
  await o.end();
  await ended();
  expect(pw.code1s).toMatchObject([{ status: 'cancelled' }]);
  expect(pw.hash).toBeNull();
  expect(await keys()).toBe(0);
  expect((await unlink(linkId)).body.link).toEqual(NOT_LINKED);
});

test('a Code 1 still open only in PlateWatch holds up the end, and shows as a shared alarm', async () => {
  const { linkId } = (await link()).body.link;
  pw.code1s.push({ id: randomUUID(), officerNumber: '9999', officerName: null, raisedAt: Date.now(), alarm: randomUUID(), status: 'active' });
  await unlink(linkId);
  await until(async () => expect(await read()).toMatchObject({ state: 'unlinking', waitingFor: 'shared_alarm', openSharedAlarms: 0, problem: null }));
  expect(await keys()).toBe(1);
  pw.code1s[0]!.status = 'cleared';
  await ended();
});

test('linked again after an unlink: a new key, and the switch is off', async () => {
  const first = (await link()).body.link;
  await turn(true);
  const was = pw.hash;
  await unlink(first.linkId);
  await ended();
  const second = (await link({ council: 'com', branch: 'laws' })).body.link;
  expect(second).toMatchObject({ state: 'linked', branch: 'laws', sharing: false });
  expect(pw.hash).not.toBe(was);
  // A late repeat of the first unlink.
  expect(await unlink(first.linkId)).toMatchObject({ status: 409, body: { error: 'link_changed' } });
  expect(await read()).toMatchObject({ state: 'linked', linkId: second.linkId });
});

test('with PlateWatch away, linking and unlinking say so, and finish by themselves after a restart', async () => {
  pw.mode = 'down';
  const { body } = await link();
  expect(body.link).toMatchObject({ state: 'linking', waitingFor: 'platewatch', problem: 'platewatch_unreachable' });
  expect((await turn(true)).json()).toEqual({ error: 'link_not_set_up' });
  await restart();
  pw.mode = 'ok';
  await until(async () => expect(await read()).toMatchObject({ state: 'linked', problem: null, waitingFor: null }));
  expect(new Set(puts().map((p) => p.body.keySha256)).size).toBe(1);
  pw.mode = 'silent';
  await unlink(body.link.linkId);
  await until(async () => expect(await read()).toMatchObject({ state: 'unlinking', waitingFor: 'platewatch', problem: 'platewatch_unreachable' }));
  await restart();
  pw.mode = 'ok';
  await ended();
  expect(pw.hash).toBeNull();
});

test.each(['linking', 'unlinking'])('with PlateWatch gone halfway through %s, alarms here are raised, arrive and end as quickly as ever', async (state) => {
  if (state === 'linking') pw.mode = 'silent';
  const { linkId } = (await link()).body.link;
  if (state === 'unlinking') {
    await turn(true);
    const before = await officer();
    await before.press();
    await until(() => expect(pw.code1s).toHaveLength(1));
    pw.mode = 'silent';
    await unlink(linkId);
  }
  await until(async () => expect(await read()).toMatchObject({ state, problem: 'platewatch_unreachable' }));
  const o = await officer(), other = await officer();
  const t = Date.now();
  const id = await o.press();
  // The other officer's phone is on the other server.
  const at = (path: string) => apps[1]!.inject({ method: 'POST', url: `/api/officer/alarms/${id}/${path}`, payload: {}, headers: other.headers });
  expect((await at('acknowledge')).json().alarm).toMatchObject({ id, endedAt: null, responding: true });
  const list = await apps[1]!.inject({ url: '/api/admin/alarms', headers: { cookie } });
  expect(list.json().alarms.map((a: { id: string }) => a.id)).toContain(id);
  expect((await o.end()).alarm).toMatchObject({ id, outcome: 'false_alarm', endedAt: expect.any(String) });
  expect(Date.now() - t).toBeLessThan(600);
  expect(await read()).toMatchObject({ state });
});

test('a lost answer leaves one key after linking and none after unlinking', async () => {
  pw.next = ['unheard'];
  const { linkId } = (await link()).body.link;
  await until(async () => expect((await read()).state).toBe('linked'));
  expect(puts().length).toBeGreaterThan(1);
  expect(new Set(puts().map((p) => p.body.keySha256))).toEqual(new Set([pw.hash]));
  pw.next = ['unheard'];
  await unlink(linkId);
  await ended();
  expect(pw.hash).toBeNull();
});

test('an answer that is not from PlateWatch itself settles nothing', async () => {
  pw.next = ['proxy401', 'proxy404'];
  const { linkId } = (await link()).body.link;
  await until(async () => expect((await read()).state).toBe('linked'));
  expect(puts()).toHaveLength(3);
  pw.next = ['proxy401', 'proxy404', 'proxy401'];
  await unlink(linkId);
  await ended();
  expect(pw.hash).toBeNull();
});

test('refused by PlateWatch, nothing is kept and the other link there still stands', async () => {
  pw.hash = sha256('another');
  expect(await link()).toMatchObject({ status: 409, body: { error: 'platewatch_refused', reason: 'already_linked' } });
  expect(await read()).toMatchObject({ state: 'not_linked' });
  expect(await keys()).toBe(0);
  expect(pw.hash).toBe(sha256('another'));
  expect(await link({ council: 'nowhere', branch: 'parking' })).toMatchObject({ status: 409, body: { error: 'platewatch_refused', reason: 'not_found' } });
});

test('refused only after a lost answer, the key is taken back first and the operator is told', async () => {
  pw.next = ['replaced'];
  await link();
  await until(async () => expect(await read()).toMatchObject({ state: 'not_linked', problem: 'platewatch_refused' }));
  expect(pw.calls.at(-1)!.method).toBe('DELETE');
  expect(pw.hash).toBe(sha256('another'));
  pw.hash = null;
  expect((await link()).body.link).toMatchObject({ state: 'linked', problem: null });
});

test('cancelled while the first request is still on its way, no hash is left behind', async () => {
  // The steady round may try again before the cancel.
  pw.next = ['slow', 'down', 'down'];
  const { linkId, state } = (await link()).body.link;
  expect(state).toBe('linking');
  expect((await unlink(linkId)).body.link.state).toBe('unlinking');
  await ended();
  await settled(500);
  expect(pw.hash).toBeNull();
});

test('linked by a second try and unlinked while the first is still on its way, no hash is left behind', async () => {
  pw.next = ['slow'];
  const { linkId } = (await link()).body.link;
  await until(async () => expect((await read()).state).toBe('linked'));
  await unlink(linkId);
  await ended();
  await settled(700);
  expect(pw.hash).toBeNull();
});

test('a Code 1 that PlateWatch tells of just as the link is removed is not taken over', async () => {
  const { linkId } = (await link()).body.link;
  await turn(true);
  const o = await officer();
  pw.during = async () => {
    await unlink(linkId);
    pw.code1s.push({ id: randomUUID(), officerNumber: o.number, officerName: null, raisedAt: Date.now(), alarm: null, status: 'active' });
  };
  await ended();
  expect((await c.pool.query('select 1 from alarms')).rowCount).toBe(0);
});

test('an alarm not yet shared as the link is removed stays here', async () => {
  const { linkId } = (await link()).body.link;
  await turn(true);
  const o = await officer(), q = await c.pool.connect();
  try {
    // What an unlink holds and does, stretched out over several rounds.
    await q.query('begin');
    await q.query('select 1 from alarm_state for update');
    await c.pool.query("insert into alarms (account_id, phone_id, raised_by) select id, gen_random_uuid(), 'button' from accounts where officer_number = $1", [o.number]);
    await settled(200);
    await q.query('update platewatch_link set enabled = false');
    await q.query('commit');
  } finally {
    q.release();
  }
  await unlink(linkId);
  await ended();
  expect((await c.pool.query('select 1 from platewatch_alarms')).rowCount).toBe(0);
  expect(pw.code1s).toEqual([]);
});

test('asked at two servers at once, there is one link and one key', async () => {
  const both = await Promise.all([link(PARKING, apps[0]), link(PARKING, apps[1])]);
  expect(both.map((r) => r.status)).toEqual([200, 200]);
  expect(new Set(both.map((r) => r.body.link.linkId)).size).toBe(1);
  await until(async () => expect((await read()).state).toBe('linked'));
  expect(new Set(puts().map((p) => p.body.keySha256)).size).toBe(1);
  expect(await link({ council: 'com', branch: 'laws' })).toMatchObject({ status: 409, body: { error: 'linked_elsewhere' } });
});

test('a key removed in PlateWatch by its own command shows as refused', async () => {
  const { linkId } = (await link()).body.link;
  await turn(true);
  pw.hash = null;
  await until(async () => expect(await read()).toMatchObject({ state: 'linked', problem: 'key_refused' }));
  const o = await officer();
  await o.press();
  // Nothing can be exchanged any more, so the alarm does not hold it up.
  await unlink(linkId);
  await ended();
});

test('a link made with the command carries over and can be unlinked without the set-up key', async () => {
  const key = 'k'.repeat(43);
  pw.hash = sha256(key);
  await db.control.query('update clients set licensed_platewatch = true where id = $1', [c.client.id]);
  await setLink(c, config.secretKey, `${config.plateWatchUrl}/api/duress-link/com/parking`, key);
  expect((await turn(true)).statusCode).toBe(204);
  const now = await read();
  expect(now).toMatchObject({ state: 'linked', ...PARKING, sharing: true, linkId: expect.any(String) });
  await restart({ plateWatchUrl: undefined, plateWatchSetupKey: undefined });
  await unlink(now.linkId);
  await ended();
  expect(pw.hash).toBeNull();
  expect(await link()).toMatchObject({ status: 409, body: { error: 'setup_missing' } });
});

test('only the Platform key opens this, and a server without one has nothing here', async () => {
  const wrong = await ask('GET', '', undefined, apps[0], 'wrong');
  expect(wrong).toMatchObject({ status: 401, body: { error: 'platform_key' } });
  const asAdmin = await apps[0]!.inject({ url: '/api/platform/clients', headers: { cookie, origin: ORIGIN } });
  expect(asAdmin.statusCode).toBe(401);
  for (let i = 0; i < 12; i++) await ask('GET', '', undefined, apps[0], 'wrong');
  expect(await ask('GET', '', undefined, apps[0], 'wrong')).toMatchObject({ status: 429, body: { error: 'too_many_tries', retryAfterSeconds: expect.any(Number) } });
  // Someone else's guesses never keep the Platform out.
  expect((await ask('GET')).status).toBe(200);
  const { platformKeySha256: _, ...without } = config;
  const app = await buildApp(db, without);
  expect(await ask('GET', '', undefined, app)).toMatchObject({ status: 404, body: { error: 'not_available' } });
  await app.close();
});

test('strange requests are refused and change nothing', async () => {
  for (const change of [{ council: 'COM' }, { branch: '../x' }, { reason: 'no' }, { operator: { id: 'op-1' } }, { url: 'https://elsewhere.example' }]) {
    expect(await ask('POST', `/${c.client.id}/link`, { ...PARKING, operator, reason, ...change })).toEqual({ status: 400, body: { error: 'bad_request' } });
  }
  expect(await ask('GET', `/${randomUUID()}`)).toEqual({ status: 404, body: { error: 'not_found' } });
  expect(await ask('GET', '/ALPHA')).toEqual({ status: 404, body: { error: 'not_found' } });
  expect(pw.calls).toEqual([]);
});

test('the record says who and why, and no answer tells of an officer, a place or a key', async () => {
  const { linkId } = (await link()).body.link;
  await turn(true);
  const o = await officer();
  const id = await o.press();
  await until(() => expect(pw.code1s).toHaveLength(1));
  const all = JSON.stringify((await ask('GET')).body) + JSON.stringify((await unlink(linkId)).body);
  for (const secret of [o.number, `TEST${n}`, id, pw.hash!, SETUP_KEY, PLATFORM_KEY]) expect(all).not.toContain(secret);
  await o.end();
  await ended();
  const { rows } = await c.pool.query("select actor, action, detail from audit where action like 'platewatch_%link%' order by id");
  expect(rows).toEqual([
    { actor: 'Sam Operator (CivicMAPS)', action: 'platewatch_link_asked', detail: { ...PARKING, operatorId: 'op-1', reason: 'New licence' } },
    { actor: 'CivicMAPS', action: 'platewatch_linked', detail: {} },
    { actor: 'SMITH', action: 'platewatch_link', detail: { on: true } },
    { actor: 'Sam Operator (CivicMAPS)', action: 'platewatch_unlink_asked', detail: { operatorId: 'op-1', reason } },
    { actor: 'CivicMAPS', action: 'platewatch_unlinked', detail: {} },
  ]);
});

test('a link made before this version carries over as linked, with its key and its switch', async () => {
  await c.pool.query("insert into platewatch_link (url, key_sealed, enabled, held_until) values ('https://platewatch.example/api/duress-link/com/parking', 'sealed', true, 'infinity')");
  await db.control.query('update clients set licensed_platewatch = true where id = $1', [c.client.id]);
  await c.pool.query('alter table platewatch_link drop column link_id, drop column state, drop column since, drop column problem, drop column settles_at, drop column refused');
  await c.pool.query("delete from schema_migrations where id = '006_link_control.sql'");
  await db.prepareClient(c.client.id);
  expect(await read()).toMatchObject({ state: 'linked', ...PARKING, linkId: expect.any(String), sharing: true, problem: null });
  expect((await c.pool.query('select key_sealed from platewatch_link')).rows).toEqual([{ key_sealed: 'sealed' }]);
});
