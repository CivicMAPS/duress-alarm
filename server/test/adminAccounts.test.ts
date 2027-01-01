import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { ORIGIN, post, signInNew } from './adminHelpers.ts';
import { addAccount, freshDatabase } from './helpers.ts';

const PASSWORD = 'correct horse battery';
let db: Database, alpha: ClientDb, bravo: ClientDb, app: FastifyInstance, hash: string, cookie: string, adminId: string, n = 0;

beforeAll(async () => {
  ({ db } = await freshDatabase());
  const make = async (code: string) => db.forClient((await createClient(db, { code, name: code, timeZone: 'Australia/Brisbane' })).id);
  alpha = await make('ALPHA');
  bravo = await make('BRAVO');
  hash = await hashPassword(PASSWORD);
  app = await buildApp(db, testConfig());
  adminId = await addAccount(alpha, { role: 'administrator', lastName: 'MORGAN', email: 'morgan@example.gov.au', passwordHash: hash });
  ({ cookie } = await signInNew(app, 'ALPHA', 'morgan@example.gov.au', PASSWORD));
});
afterAll(() => app.close());
beforeEach(async () => {
  await db.control.query("update clients set status = 'active'");
  await db.control.query('delete from failures');
});

const send = (method: 'POST' | 'PATCH' | 'PUT' | 'GET', path: string, payload?: object, as = cookie) =>
  app.inject({ method, url: `/api/admin/${path}`, headers: { cookie: as, origin: ORIGIN }, ...(payload ? { payload } : {}) });
const officer = (more: object = {}) => ({ role: 'officer', lastName: 'Patel', number: `P${++n}`, email: `p${n}@example.gov.au`, ...more });
const create = async (more: object = {}) => (await send('POST', 'accounts', officer(more))).json() as { id: string; temporaryPassword: string };
const signOn = (login: string, password: string, more: object = {}) => app.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: 'ALPHA', login, password, appVersion: '1.0.0', ...more } });
const audit = async (subject: string) => (await alpha.pool.query('select actor, action, detail from audit where subject = $1 order by id', [subject])).rows;

test('a new officer signs on with the temporary password and chooses their own', async () => {
  const made = await create({ number: 'k77' });
  expect(made.temporaryPassword).toHaveLength(16);
  expect((await signOn('K77', made.temporaryPassword)).json().error).toBe('new_password_needed');
  const r = await signOn('K77', made.temporaryPassword, { newPassword: 'four plain words here' });
  expect(r.json().officer).toEqual({ lastName: 'PATEL', number: 'K77' });
  const log = await audit(made.id);
  expect(log[0]).toMatchObject({ actor: 'MORGAN', action: 'account_created' });
  expect(JSON.stringify(log)).not.toContain(made.temporaryPassword);
});

test('a number or email is used once, in any case, even by a disabled account', async () => {
  const first = await create({ number: 'AB1', email: 'one@example.gov.au' });
  await send('PATCH', `accounts/${first.id}`, { disabled: true });
  const again = await send('POST', 'accounts', officer({ number: 'ab1' }));
  expect([again.statusCode, again.json()]).toEqual([409, { error: 'number_taken' }]);
  expect((await send('POST', 'accounts', officer({ email: 'ONE@example.gov.au' }))).json()).toEqual({ error: 'email_taken' });
  const other = await create();
  expect((await send('PATCH', `accounts/${other.id}`, { number: 'Ab1' })).json()).toEqual({ error: 'number_taken' });
});

test('badly formed details are refused', async () => {
  for (const bad of [{ number: 'A B' }, { number: 'X'.repeat(13) }, { number: undefined }, { lastName: ' ' }, { email: 'nope' }, { role: 'boss' }]) {
    expect((await send('POST', 'accounts', officer(bad))).statusCode).toBe(400);
  }
  expect((await send('POST', 'accounts', { role: 'administrator', lastName: 'Clarke', number: '5', email: 'c@example.gov.au' })).statusCode).toBe(400);
});

test.each([['reset', 'reset'], ['disable', 'disabled']])('%s signs the officer off', async (how, reason) => {
  const made = await create();
  const login = `P${n}`;
  const { token } = (await signOn(login, made.temporaryPassword, { newPassword: 'four plain words here' })).json();
  const r = how === 'reset' ? await send('POST', `accounts/${made.id}/reset-password`) : await send('PATCH', `accounts/${made.id}`, { disabled: true });
  expect(r.statusCode).toBe(how === 'reset' ? 200 : 204);
  const me = await app.inject({ url: '/api/officer/me', headers: { authorization: `Bearer ${token}` } });
  expect(me.json()).toMatchObject({ error: 'signed_off', reason });
  expect((await signOn(login, 'four plain words here')).statusCode).toBe(401);
  if (how === 'reset') expect((await signOn(login, r.json().temporaryPassword)).json().error).toBe('new_password_needed');
});

test('a disabled account can be enabled again', async () => {
  const made = await create();
  await send('PATCH', `accounts/${made.id}`, { disabled: true });
  await send('PATCH', `accounts/${made.id}`, { disabled: false });
  expect((await signOn(`P${n}`, made.temporaryPassword)).statusCode).toBe(409);
  expect((await audit(made.id)).map((a) => a.action)).toEqual(['account_created', 'account_disabled', 'account_enabled']);
});

test('changed details are recorded as what changed', async () => {
  const made = await create();
  expect((await send('PATCH', `accounts/${made.id}`, { lastName: 'Lee' })).statusCode).toBe(204);
  expect((await audit(made.id)).at(-1)).toMatchObject({ action: 'account_changed', detail: { fields: ['lastName'] } });
});

test('the last working administrator cannot be disabled', async () => {
  const r = await send('PATCH', `accounts/${adminId}`, { disabled: true });
  expect([r.statusCode, r.json()]).toEqual([409, { error: 'last_administrator' }]);
});

test('an administrator who never set up sign-in does not count as working', async () => {
  const second = (await send('POST', 'accounts', { role: 'administrator', lastName: 'Clarke', displayName: 'R. Clarke', email: 'clarke@example.gov.au' })).json();
  expect((await send('PATCH', `accounts/${adminId}`, { disabled: true })).json()).toEqual({ error: 'last_administrator' });
  await send('PATCH', `accounts/${second.id}`, { disabled: true });
});

test('two administrators cannot disable each other at the same moment', async () => {
  const code = 'BRAVO', ids: string[] = [], cookies: string[] = [];
  for (const email of ['a@example.gov.au', 'b@example.gov.au']) {
    ids.push(await addAccount(bravo, { role: 'administrator', email, passwordHash: hash }));
    cookies.push((await signInNew(app, code, email, PASSWORD)).cookie);
  }
  const r = await Promise.all([0, 1].map((i) => send('PATCH', `accounts/${ids[1 - i]}`, { disabled: true }, cookies[i])));
  expect(r.filter((x) => x.statusCode === 204)).toHaveLength(1);
});

test('only another administrator can reset an authenticator', async () => {
  const id = await addAccount(alpha, { role: 'administrator', lastName: 'HUGHES', email: 'hughes@example.gov.au', passwordHash: hash });
  const theirs = await signInNew(app, 'ALPHA', 'hughes@example.gov.au', PASSWORD);
  const own = await send('POST', `accounts/${id}/reset-authenticator`, {}, theirs.cookie);
  expect([own.statusCode, own.json()]).toEqual([409, { error: 'own_account' }]);
  expect((await send('POST', `accounts/${id}/reset-authenticator`)).statusCode).toBe(204);
  expect((await send('GET', 'me', undefined, theirs.cookie)).statusCode).toBe(401);
  expect((await post(app, 'sign-in', { code: 'ALPHA', email: 'hughes@example.gov.au', password: PASSWORD })).json().next).toBe('enrol');
});

test('under review, new accounts stop but everything else works', async () => {
  const made = await create();
  await db.control.query("update clients set status = 'review' where id = $1", [alpha.client.id]);
  const r = await send('POST', 'accounts', officer());
  expect([r.statusCode, r.json()]).toEqual([403, { error: 'under_review' }]);
  expect((await send('POST', `accounts/${made.id}/reset-password`)).statusCode).toBe(200);
  expect((await send('PATCH', `accounts/${made.id}`, { disabled: true })).statusCode).toBe(204);
});

test("another client's account does not exist here", async () => {
  const theirs = await addAccount(bravo, { number: '1' });
  expect((await send('PATCH', `accounts/${theirs}`, { disabled: true })).statusCode).toBe(404);
  expect((await send('POST', `accounts/${theirs}/reset-password`)).statusCode).toBe(404);
  expect((await send('POST', 'accounts/not-an-id/reset-password')).statusCode).toBe(400);
});

test('settings are kept, checked and recorded', async () => {
  expect((await send('PUT', 'settings', { minAppVersion: '1.2.0', recoveryName: 'J. Hughes', recoveryContact: 'recovery@example.gov.au' })).statusCode).toBe(204);
  expect((await send('PUT', 'settings', { minAppVersion: '1.2' })).statusCode).toBe(400);
  expect((await send('GET', 'settings')).json()).toEqual({ minAppVersion: '1.2.0', recoveryName: 'J. Hughes', recoveryContact: 'recovery@example.gov.au', licensedPlateWatch: false, platewatch: { setUp: false, on: false } });
  expect((await alpha.pool.query("select count(*)::int as n from audit where action = 'settings_changed'")).rows[0].n).toBe(1);
});

test('administrators are listed with whether sign-in is set up', async () => {
  const { rows } = (await send('GET', 'administrators')).json();
  expect(rows).toContainEqual({ id: adminId, name: 'MORGAN', email: 'morgan@example.gov.au', signInSetUp: true, disabled: false });
});

test('nothing works without signing in', async () => {
  for (const [method, path] of [['POST', 'accounts'], ['GET', 'settings'], ['PUT', 'settings'], ['GET', 'administrators'], ['POST', `accounts/${adminId}/reset-password`], ['POST', `accounts/${adminId}/reset-authenticator`], ['PATCH', `accounts/${adminId}`]] as const) {
    expect((await send(method, path, method === 'POST' && path === 'accounts' ? officer() : method === 'GET' ? undefined : {}, '')).statusCode).toBe(401);
  }
});
