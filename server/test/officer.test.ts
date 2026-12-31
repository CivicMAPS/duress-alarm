import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { addAccount, freshDatabase, resetDuring } from './helpers.ts';

const PASSWORD = 'correct horse battery';
let db: Database, alpha: ClientDb, bravo: ClientDb, app: FastifyInstance, hash: string;
const logged: string[] = [];

beforeAll(async () => {
  ({ db } = await freshDatabase());
  const make = async (code: string) => db.forClient((await createClient(db, { code, name: code, timeZone: 'Australia/Brisbane' })).id);
  alpha = await make('ALPHA');
  bravo = await make('BRAVO');
  hash = await hashPassword(PASSWORD);
  await addAccount(alpha, { number: '4821', email: 'smith@example.gov.au', passwordHash: hash });
  app = await buildApp(db, testConfig({ log: (l) => logged.push(l) }));
});
afterAll(() => app.close());
beforeEach(async () => { await db.control.query('delete from failures'); });

const signOn = (body: Record<string, unknown> = {}, remoteAddress = '192.0.2.1') => app.inject({
  method: 'POST', url: '/api/officer/sign-on', remoteAddress,
  payload: { code: 'alpha', login: '4821', password: PASSWORD, appVersion: '1.0.0', ...body },
});
const call = (token: string, method: 'GET' | 'POST', path: string, payload?: object) =>
  app.inject({ method, url: `/api/officer/${path}`, headers: { authorization: `Bearer ${token}` }, ...(payload ? { payload } : {}) });
const tokenOf = async (body = {}) => (await signOn(body)).json().token as string;

test('signs on by number or email', async () => {
  for (const login of ['4821', ' 4821 ', 'smith@example.gov.au', 'SMITH@example.gov.au']) {
    const r = await signOn({ login });
    expect(r.statusCode).toBe(200);
    expect(r.json()).toMatchObject({ officer: { lastName: 'SMITH', number: '4821' }, clientName: 'ALPHA', minAppVersion: '0.0.0' });
  }
});

test('every kind of wrong detail looks the same', async () => {
  await addAccount(alpha, { role: 'administrator', email: 'admin@example.gov.au', passwordHash: hash });
  const off = await addAccount(alpha, { number: '900', passwordHash: hash });
  await alpha.pool.query('update accounts set disabled_at = now() where id = $1', [off]);
  for (const body of [{ code: 'NOBODY' }, { login: '1' }, { password: 'wrong' }, { login: 'admin@example.gov.au' }, { login: '900' }]) {
    const r = await signOn(body);
    expect([r.statusCode, r.json()]).toEqual([401, { error: 'wrong_details' }]);
  }
});

test('a request with missing or odd fields is refused', async () => {
  for (const body of [{ login: undefined }, { password: 5 }, { code: ['ALPHA'] }, { login: '' }, { appVersion: 'x' }]) expect((await signOn(body)).statusCode).toBe(400);
});

test('a temporary password must be replaced and then stops working', async () => {
  const temporary = 'Temp2345Temp2345';
  await addAccount(alpha, { number: '700', passwordHash: await hashPassword(temporary), temporaryUntil: new Date(Date.now() + 3_600_000) });
  const go = (body: object) => signOn({ login: '700', password: temporary, ...body });
  let r = await go({});
  expect([r.statusCode, r.json()]).toEqual([409, { error: 'new_password_needed' }]);
  r = await go({ newPassword: 'short' });
  expect([r.statusCode, r.json()]).toEqual([400, { error: 'password_rule', message: 'Use at least 12 characters.' }]);
  r = await go({ newPassword: temporary });
  expect(r.json()).toEqual({ error: 'password_rule', message: 'Choose a password you have not just used.' });
  expect((await go({ newPassword: 'four plain words here' })).statusCode).toBe(200);
  expect((await go({})).statusCode).toBe(401);
  expect((await go({ password: 'four plain words here' })).statusCode).toBe(200);
});

test('an expired temporary password does not work', async () => {
  await addAccount(alpha, { number: '701', passwordHash: hash, temporaryUntil: new Date(Date.now() - 1_000) });
  expect((await signOn({ login: '701' })).statusCode).toBe(401);
});

test('a new password is ignored unless the old one was temporary', async () => {
  expect((await signOn({ newPassword: 'something else entirely' })).statusCode).toBe(200);
  expect((await signOn()).statusCode).toBe(200);
});

test('the second phone replaces the first', async () => {
  const first = await tokenOf(), second = await tokenOf();
  const r = await call(first, 'GET', 'me');
  expect(r.statusCode).toBe(401);
  expect(r.json()).toMatchObject({ error: 'signed_off', reason: 'replaced', at: expect.stringMatching(/^\d{4}-.*Z$/) });
  expect((await call(second, 'GET', 'me')).json()).toMatchObject({ officer: { number: '4821' }, clientName: 'ALPHA' });
});

test('sign-ons at the same moment leave one open session', async () => {
  const all = await Promise.all([signOn(), signOn(), signOn()]);
  expect(all.map((r) => r.statusCode)).toEqual([200, 200, 200]);
  const { rows } = await alpha.pool.query("select count(*)::int as n from sessions s join accounts a on a.id = account_id where officer_number = '4821' and ended_at is null");
  expect(rows[0].n).toBe(1);
});

test('forty officers can sign on together', async () => {
  const numbers = Array.from({ length: 40 }, (_, i) => String(2000 + i));
  for (const number of numbers) await addAccount(alpha, { number, passwordHash: hash });
  const all = await Promise.all(numbers.map((login) => signOn({ login })));
  expect(all.filter((r) => r.statusCode !== 200)).toEqual([]);
});

test('guessing is slowed for one login from one address only', async () => {
  for (let i = 0; i < 10; i++) expect((await signOn({ password: 'wrong' })).statusCode).toBe(401);
  const r = await signOn();
  expect([r.statusCode, r.json().error]).toEqual([429, 'too_many_tries']);
  expect(r.json().retryAfterSeconds).toBeGreaterThan(0);
  expect((await signOn({}, '192.0.2.2')).statusCode).toBe(200);
});

test('one address cannot guess across many logins', async () => {
  for (let i = 0; i < 100; i++) await signOn({ login: `9${i}`, password: 'wrong' });
  expect((await signOn({ login: '5555' })).statusCode).toBe(429);
});

test('signing off ends the session and can be repeated', async () => {
  const token = await tokenOf();
  expect((await call(token, 'POST', 'sign-off')).statusCode).toBe(204);
  expect((await call(token, 'POST', 'sign-off')).statusCode).toBe(204);
  expect((await call(token, 'GET', 'me')).json()).toMatchObject({ error: 'signed_off', reason: 'signed_off' });
});

test('changing the password keeps the officer signed on', async () => {
  const id = await addAccount(alpha, { number: '702', passwordHash: hash });
  const token = await tokenOf({ login: '702' });
  expect((await call(token, 'POST', 'password', { password: 'wrong', newPassword: 'four plain words here' })).json()).toEqual({ error: 'wrong_details' });
  expect((await call(token, 'POST', 'password', { password: PASSWORD, newPassword: 'four plain words here' })).statusCode).toBe(204);
  expect((await call(token, 'GET', 'me')).statusCode).toBe(200);
  expect((await signOn({ login: '702', password: 'four plain words here' })).statusCode).toBe(200);
  expect((await alpha.pool.query("select 1 from audit where subject = $1 and action = 'password_changed'", [id])).rowCount).toBe(1);
});

test('a password reset beats a change already under way', async () => {
  const id = await addAccount(alpha, { number: '710', passwordHash: hash });
  const token = await tokenOf({ login: '710' });
  const reset = await hashPassword('Temp2345Temp2345');
  const r = await resetDuring(alpha, id, reset, () => call(token, 'POST', 'password', { password: PASSWORD, newPassword: 'a stolen phone picks this' }));
  expect(r.statusCode).toBe(403);
  const { rows } = await alpha.pool.query('select password_hash, temporary_until from accounts where id = $1', [id]);
  expect(rows[0].password_hash).toBe(reset);
  expect(rows[0].temporary_until).not.toBeNull();
});

test('a token works only for the client that issued it', async () => {
  const token = await tokenOf();
  const moved = `${bravo.client.id.replaceAll('-', '')}.${token.split('.')[1]}`;
  for (const bad of [moved, 'nonsense', '']) {
    const r = await call(bad, 'GET', 'me');
    expect([r.statusCode, r.json()]).toEqual([401, { error: 'not_signed_on' }]);
  }
});

test('a client under review can still sign on', async () => {
  await db.control.query("update clients set status = 'review' where id = $1", [alpha.client.id]);
  expect((await signOn()).statusCode).toBe(200);
});

test('nothing private is logged', async () => {
  const token = await tokenOf();
  await call(token, 'GET', 'me');
  expect(logged.length).toBeGreaterThan(0);
  expect(logged.join('\n')).not.toMatch(new RegExp(`4821|smith|192\\.0|${PASSWORD}|${token}`, 'i'));
});
