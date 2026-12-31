import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, beforeEach, expect, test } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { codeFrom, cookieOf, ORIGIN, post, signInNew } from './adminHelpers.ts';
import { addAccount, freshDatabase, resetDuring } from './helpers.ts';

const PASSWORD = 'correct horse battery';
let db: Database, alpha: ClientDb, app: FastifyInstance, hash: string, n = 0;

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha Council', timeZone: 'Australia/Brisbane' })).id);
  hash = await hashPassword(PASSWORD);
  app = await buildApp(db, testConfig());
});
afterAll(() => app.close());
beforeEach(async () => { await db.control.query('delete from failures'); });

async function admin(temporary = false): Promise<{ email: string; id: string }> {
  const email = `admin${++n}@example.gov.au`;
  return { email, id: await addAccount(alpha, { role: 'administrator', lastName: 'MORGAN', email, passwordHash: hash, temporaryUntil: temporary ? new Date(Date.now() + 60_000) : null }) };
}
const signIn = (email: string, password = PASSWORD) => post(app, 'sign-in', { code: 'ALPHA', email, password });
const me = (cookie: string, headers = {}) => app.inject({ url: '/api/admin/me', headers: { cookie, ...headers } });

test('a new administrator sets a password, then an authenticator, then is signed in', async () => {
  const { email } = await admin(true);
  const first = (await signIn(email)).json();
  expect(first.next).toBe('password');
  const { challenge } = first;
  expect((await post(app, 'enrol', { challenge })).json()).toEqual({ error: 'wrong_step', next: 'password' });
  expect((await post(app, 'new-password', { challenge, newPassword: 'short' })).json().error).toBe('password_rule');
  expect((await post(app, 'new-password', { challenge, newPassword: 'four plain words here' })).json()).toEqual({ next: 'enrol' });
  const { otpauthUri } = (await post(app, 'enrol', { challenge })).json();
  expect(otpauthUri).toMatch(/^otpauth:\/\/totp\/.*secret=[A-Z2-7]{32}&issuer=/);
  const done = await post(app, 'verify', { challenge, totp: codeFrom(otpauthUri) });
  expect(done.statusCode).toBe(204);
  expect(done.headers['set-cookie']).toMatch(/^__Host-duress=[^;]+; .*Path=\/.*HttpOnly.*Secure.*SameSite=Strict/);
  expect((await me(cookieOf(done))).json()).toMatchObject({ name: 'MORGAN', clientName: 'Alpha Council', timeZone: 'Australia/Brisbane' });
});

test('next time the code is asked for, and a used code is refused', async () => {
  const { email } = await admin();
  const { uri } = await signInNew(app, 'ALPHA', email, PASSWORD);
  const r = (await signIn(email)).json();
  expect(r.next).toBe('code');
  expect((await post(app, 'enrol', { challenge: r.challenge })).json().error).toBe('wrong_step');
  expect((await post(app, 'verify', { challenge: r.challenge, totp: codeFrom(uri) })).json()).toEqual({ error: 'wrong_code' });
  expect((await post(app, 'verify', { challenge: r.challenge, totp: codeFrom(uri, 1) })).statusCode).toBe(204);
  expect((await post(app, 'verify', { challenge: r.challenge, totp: codeFrom(uri, 1) })).json()).toEqual({ error: 'start_again' });
});

test('no cookie before the code is right', async () => {
  const { email } = await admin();
  expect((await signIn(email)).headers['set-cookie']).toBeUndefined();
  expect((await me('')).json()).toEqual({ error: 'not_signed_in' });
});

test('five wrong codes end the attempt', async () => {
  const { email } = await admin();
  const { uri } = await signInNew(app, 'ALPHA', email, PASSWORD);
  const { challenge } = (await signIn(email)).json();
  for (let i = 0; i < 5; i++) expect((await post(app, 'verify', { challenge, totp: '000000' })).statusCode).toBe(401);
  expect((await post(app, 'verify', { challenge, totp: codeFrom(uri, 1) })).json()).toEqual({ error: 'start_again' });
});

test('codes cannot be guessed by starting again from other addresses', async () => {
  const { email } = await admin();
  await signInNew(app, 'ALPHA', email, PASSWORD);
  let last = 0;
  for (let i = 0; i < 25 && last !== 429; i++) {
    const from = { remoteAddress: `192.0.2.${i}`, method: 'POST' as const, headers: { origin: ORIGIN } };
    const s = await app.inject({ ...from, url: '/api/admin/sign-in', payload: { code: 'ALPHA', email, password: PASSWORD } });
    last = (await app.inject({ ...from, url: '/api/admin/verify', payload: { challenge: s.json().challenge, totp: '000000' } })).statusCode;
  }
  expect(last).toBe(429);
});

test('an attempt lasts five minutes', async () => {
  const { email, id } = await admin();
  const { challenge } = (await signIn(email)).json();
  await alpha.pool.query("update challenges set expires_at = expires_at - interval '5 minutes' where account_id = $1", [id]);
  expect((await post(app, 'enrol', { challenge })).json()).toEqual({ error: 'start_again' });
});

test('wrong details and officer accounts look the same', async () => {
  await addAccount(alpha, { number: '1', email: 'officer@example.gov.au', passwordHash: hash });
  const { email, id } = await admin();
  await alpha.pool.query('update accounts set disabled_at = now() where id = $1', [id]);
  for (const r of [await signIn('officer@example.gov.au'), await signIn(email), await signIn('x@example.gov.au'), await signIn((await admin()).email, 'wrong')]) {
    expect([r.statusCode, r.json()]).toEqual([401, { error: 'wrong_details' }]);
  }
});

test('a session ends after 30 idle minutes, and refreshing the page by itself is not activity', async () => {
  const { email, id } = await admin();
  const { cookie } = await signInNew(app, 'ALPHA', email, PASSWORD);
  const idle = (minutes: number) => alpha.pool.query('update sessions set last_seen_at = now() - make_interval(mins => $2) where account_id = $1', [id, minutes]);
  await idle(29);
  expect((await me(cookie, { 'x-automatic': '1' })).statusCode).toBe(200);
  expect((await alpha.pool.query("select last_seen_at < now() - interval '28 minutes' as old from sessions where account_id = $1", [id])).rows[0].old).toBe(true);
  expect((await me(cookie)).statusCode).toBe(200);
  expect((await alpha.pool.query("select last_seen_at > now() - interval '1 minute' as fresh from sessions where account_id = $1", [id])).rows[0].fresh).toBe(true);
  await idle(31);
  expect((await me(cookie)).json()).toEqual({ error: 'signed_out' });
});

test('a session never lasts more than 12 hours', async () => {
  const { email, id } = await admin();
  const { cookie } = await signInNew(app, 'ALPHA', email, PASSWORD);
  await alpha.pool.query("update sessions set started_at = now() - interval '12 hours 1 minute' where account_id = $1", [id]);
  expect((await me(cookie)).statusCode).toBe(401);
});

test('signing out ends the session', async () => {
  const { cookie } = await signInNew(app, 'ALPHA', (await admin()).email, PASSWORD);
  expect((await post(app, 'sign-out', {}, { cookie })).statusCode).toBe(204);
  expect((await me(cookie)).json()).toEqual({ error: 'signed_out' });
});

test('changes from another site are refused', async () => {
  const { email } = await admin();
  for (const headers of [{ origin: 'https://evil.test' }, {}]) {
    const r = await app.inject({ method: 'POST', url: '/api/admin/sign-in', headers: headers as Record<string, string>, payload: { code: 'ALPHA', email, password: PASSWORD } });
    expect([r.statusCode, r.json()]).toEqual([403, { error: 'wrong_origin' }]);
  }
});

test('an officer token cannot open the administrator page', async () => {
  await addAccount(alpha, { number: '77', passwordHash: hash });
  const { token } = (await app.inject({ method: 'POST', url: '/api/officer/sign-on', payload: { code: 'ALPHA', login: '77', password: PASSWORD, appVersion: '1.0.0' } })).json();
  expect((await me(`__Host-duress=${token}`)).statusCode).toBe(401);
});

test('an encoded address does not get round the origin check', async () => {
  const r = await app.inject({ method: 'POST', url: '/api/%61dmin/sign-in', headers: { origin: 'https://evil.test' }, payload: { code: 'ALPHA', email: 'x@example.gov.au', password: 'x' } });
  expect(r.statusCode).toBe(403);
});

test('a password reset beats a sign-in already under way', async () => {
  const email = 'overlap@example.gov.au';
  const id = await addAccount(alpha, { role: 'administrator', email, passwordHash: await hashPassword('Temp2345Temp2345'), temporaryUntil: new Date(Date.now() + 3_600_000) });
  const start = () => post(app, 'sign-in', { code: 'ALPHA', email, password: 'Temp2345Temp2345' });
  const { challenge } = (await start()).json();
  const second = await hashPassword('Temp6789Temp6789');
  const chosen = await resetDuring(alpha, id, second, () => post(app, 'new-password', { challenge, newPassword: 'chosen with the old one' }));
  expect([chosen.statusCode, chosen.json()]).toEqual([401, { error: 'start_again' }]);
  expect((await alpha.pool.query('select password_hash from accounts where id = $1', [id])).rows[0].password_hash).toBe(second);

  await alpha.pool.query('update accounts set password_hash = $2 where id = $1', [id, await hashPassword('Temp2345Temp2345')]);
  const begun = await resetDuring(alpha, id, second, start);
  expect([begun.statusCode, begun.json()]).toEqual([401, { error: 'wrong_details' }]);
});
