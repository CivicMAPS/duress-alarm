import { execFile } from 'node:child_process';
import { afterAll, beforeAll, expect, test } from 'vitest';
import type { FastifyInstance } from 'fastify';
import { buildApp } from '../src/app.ts';
import { findClientByCode } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { keyHash } from '../src/linkControl.ts';
import { openSealed } from '../src/totp.ts';
import { cookieOf, post, signInNew } from './adminHelpers.ts';
import { freshDatabase } from './helpers.ts';

let db: Database, url: string, app: FastifyInstance;
beforeAll(async () => {
  ({ db, url } = await freshDatabase());
  app = await buildApp(db, testConfig());
});
afterAll(() => app.close());

/** Run a command as CivicMAPS would. Only the database address and the secret key are set. */
const run = (...args: string[]) => new Promise<{ code: number; out: string }>((done) => {
  execFile(process.execPath, ['--no-warnings', 'src/cli.ts', ...args], { env: { PATH: process.env.PATH, DATABASE_URL: url, DURESS_SECRET_KEY: 'ab'.repeat(32) } },
    (e, stdout, stderr) => done({ code: e ? Number(e.code) : 0, out: stdout + stderr }));
});
async function password(): Promise<{ plain: string; hash: string }> {
  const { out } = await run('make-password');
  return { plain: /Password: (\S+)/.exec(out)![1]!, hash: /Hash: (\S+)/.exec(out)![1]! };
}
const NEW = ['--name', 'Alpha Council', '--time-zone', 'Australia/Brisbane', '--admin-email', 'morgan@example.gov.au', '--admin-name', 'A. Morgan'];

test('a new client can be signed in to with the password made earlier', async () => {
  const p = await password();
  const made = await run('create-client', '--code', 'alpha', ...NEW, '--admin-hash', p.hash);
  expect(made).toMatchObject({ code: 0 });
  expect(made.out).not.toContain(p.hash);
  const r = await post(app, 'sign-in', { code: 'ALPHA', email: 'morgan@example.gov.au', password: p.plain });
  expect(r.json().next).toBe('password');
});

test('a used code, a missing detail or a plain password changes nothing', async () => {
  const { hash } = await password();
  const before = (await run('list-clients')).out;
  expect(await run('create-client', '--code', 'ALPHA', ...NEW, '--admin-hash', hash)).toMatchObject({ code: 1, out: expect.stringContaining('already used') });
  expect(await run('create-client', '--code', 'BRAVO', ...NEW)).toMatchObject({ code: 1, out: expect.stringContaining('--admin-hash') });
  expect(await run('create-client', '--code', 'BRAVO', ...NEW, '--admin-hash', 'my password')).toMatchObject({ code: 1, out: expect.stringContaining('make-password') });
  expect((await run('list-clients')).out).toBe(before);
});

test('an administrator with no way in can be reset', async () => {
  const start = await password();
  await run('create-client', '--code', 'CHARLIE', ...NEW, '--admin-hash', start.hash);
  const c = (await findClientByCode(db, 'CHARLIE'))!;
  await c.pool.query('update accounts set temporary_until = null');
  const { cookie } = await signInNew(app, 'CHARLIE', 'morgan@example.gov.au', start.plain);
  expect(cookie).not.toBe('');
  const p = await password();
  expect((await run('reset-administrator', '--code', 'CHARLIE', '--email', 'MORGAN@example.gov.au', '--hash', p.hash)).code).toBe(0);
  expect((await app.inject({ url: '/api/admin/me', headers: { cookie } })).statusCode).toBe(401);
  const { challenge, next } = (await post(app, 'sign-in', { code: 'CHARLIE', email: 'morgan@example.gov.au', password: p.plain })).json();
  expect(next).toBe('password');
  expect((await post(app, 'new-password', { challenge, newPassword: 'four plain words here' })).json().next).toBe('enrol');
  expect(cookieOf(await post(app, 'enrol', { challenge }))).toBe('');
  const { rows } = await c.pool.query("select actor from audit where action = 'administrator_reset'");
  expect(rows).toEqual([{ actor: 'CivicMAPS' }]);
  expect((await run('reset-administrator', '--code', 'CHARLIE', '--email', 'nobody@example.gov.au', '--hash', p.hash)).code).toBe(1);
});

test('service status and licence are set separately', async () => {
  expect((await run('set-client', '--code', 'alpha', '--status', 'review')).code).toBe(0);
  expect((await run('set-client', '--code', 'alpha', '--platewatch', 'on')).code).toBe(0);
  expect((await findClientByCode(db, 'ALPHA'))!.client).toMatchObject({ status: 'review', licensedPlateWatch: true });
  expect((await run('set-client', '--code', 'alpha', '--status', 'stopped')).code).toBe(1);
  expect((await run('set-client', '--code', 'alpha')).code).toBe(1);
  expect((await run('list-clients')).out).toMatch(/^ALPHA +review +PlateWatch on$/m);
});

test('an unknown command shows the commands', async () => {
  expect(await run('explode')).toMatchObject({ code: 1, out: expect.stringContaining('create-client') });
});

test('a client left half made can be finished with the same command', async () => {
  const { hash } = await password();
  await db.control.query("insert into clients (id, code, name, time_zone) values (gen_random_uuid(), 'HALF', 'Typo', 'Australia/Perth')");
  expect(await run('create-client', '--code', 'HALF', ...NEW, '--admin-hash', hash)).toMatchObject({ code: 0 });
  const { client, pool } = (await findClientByCode(db, 'HALF'))!;
  expect(client).toMatchObject({ name: 'Alpha Council', timeZone: 'Australia/Brisbane' });
  expect((await pool.query("select 1 from accounts where role = 'administrator'")).rowCount).toBe(1);
  expect(await run('create-client', '--code', 'HALF', ...NEW, '--admin-hash', hash)).toMatchObject({ code: 1, out: expect.stringContaining('already used') });
});

test('a PlateWatch link gives the command for PlateWatch, never the key itself', async () => {
  const PLACE = 'https://platewatch.example/api/duress-link/com/parking';
  expect(await run('link-platewatch', '--code', 'alpha', '--url', 'http://platewatch.example/api/duress-link/com/parking')).toMatchObject({ code: 1 });
  expect(await run('link-platewatch', '--code', 'alpha', '--url', 'https://platewatch.example/')).toMatchObject({ code: 1 });
  const made = await run('link-platewatch', '--code', 'alpha', '--url', PLACE);
  expect(made.code).toBe(0);
  const { pool } = (await findClientByCode(db, 'ALPHA'))!;
  const { rows: [link] } = await pool.query('select url, key_sealed, enabled from platewatch_link');
  expect(link).toMatchObject({ url: PLACE, enabled: false });
  const key = openSealed(Buffer.from('ab'.repeat(32), 'hex'), link.key_sealed).toString();
  expect(made.out).toContain(`duress-link --council com --branch parking --key-sha256 ${keyHash(key)}`);
  expect(made.out).not.toContain(key);
});

test('the licence switched off also switches sharing off, and it stays off when the licence returns', async () => {
  const { pool } = (await findClientByCode(db, 'ALPHA'))!;
  await run('set-client', '--code', 'alpha', '--platewatch', 'on');
  await pool.query('update platewatch_link set enabled = true');
  expect((await run('set-client', '--code', 'alpha', '--platewatch', 'off')).code).toBe(0);
  await run('set-client', '--code', 'alpha', '--platewatch', 'on');
  expect((await pool.query('select enabled from platewatch_link')).rows).toEqual([{ enabled: false }]);
});

test('a link can be removed with a command when CivicMAPS Platform is down', async () => {
  const { pool } = (await findClientByCode(db, 'ALPHA'))!;
  await pool.query('update platewatch_link set enabled = true, held_by = gen_random_uuid(), held_until = \'infinity\'');
  expect(await run('unlink-platewatch', '--code', 'alpha')).toMatchObject({ code: 1, out: expect.stringContaining('--reason') });
  expect(await run('unlink-platewatch', '--code', 'alpha', '--reason', 'Licence ended')).toMatchObject({ code: 0, out: expect.stringContaining('Unlinking') });
  expect((await pool.query('select state, enabled from platewatch_link')).rows).toEqual([{ state: 'unlinking', enabled: false }]);
  expect((await findClientByCode(db, 'ALPHA'))!.client.licensedPlateWatch).toBe(false);
  // Until that is done, a new key would leave the old one behind in PlateWatch.
  expect(await run('link-platewatch', '--code', 'alpha', '--url', 'https://platewatch.example/api/duress-link/com/parking')).toMatchObject({ code: 1, out: expect.stringContaining('still being removed') });
  await pool.query('delete from platewatch_link');
  expect((await run('unlink-platewatch', '--code', 'alpha', '--reason', 'Licence ended')).out).toContain('Not linked');
});
