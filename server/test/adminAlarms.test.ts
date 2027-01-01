import { randomUUID } from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import { beforeAll, beforeEach, expect, test } from 'vitest';
import { acknowledge, cancelAlarm, raiseAlarm } from '../src/alarms.ts';
import { buildApp } from '../src/app.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import type { OfficerSession } from '../src/officers.ts';
import { hashPassword } from '../src/passwords.ts';
import { post, signInNew } from './adminHelpers.ts';
import { addAccount, freshDatabase } from './helpers.ts';

let app: FastifyInstance, alpha: ClientDb, beta: ClientDb, cookie: string, n = 0;
const PASSWORD = 'correct horse battery';

async function officer(c: ClientDb, lastName: string): Promise<OfficerSession> {
  const number = String(1000 + ++n);
  const id = await addAccount(c, { lastName, number });
  const { rows } = await c.pool.query("insert into sessions (account_id, role, token_hash) values ($1, 'officer', $2) returning id", [id, randomUUID()]);
  return { db: c, sessionId: rows[0].id, officer: { id, lastName, number } };
}
const get = async (path: string, headers: Record<string, string> = { cookie }) => app.inject({ url: `/api/admin/${path}`, headers });
const close = (id: string, note: string) => post(app, `alarms/${id}/close`, { note }, { cookie });
const raise = async (s: OfficerSession) => (await raiseAlarm(s, randomUUID(), 'button')).alarm.id;

beforeAll(async () => {
  const { db } = await freshDatabase();
  const client = async (code: string) => db.forClient((await createClient(db, { code, name: code, timeZone: 'Australia/Brisbane' })).id);
  alpha = await client('ALPHA');
  beta = await client('BETA');
  const id = await addAccount(alpha, { role: 'administrator', email: 'morgan@example.gov.au', passwordHash: await hashPassword(PASSWORD) });
  await alpha.pool.query("update accounts set display_name = 'A. Morgan' where id = $1", [id]);
  app = await buildApp(db, testConfig());
  ({ cookie } = await signInNew(app, 'ALPHA', 'morgan@example.gov.au', PASSWORD));
});
beforeEach(() => alpha.pool.query('truncate alarms, acknowledgements cascade'));

test('an alarm shows how it was raised, who answered, and when the phone was last heard', async () => {
  const smith = await officer(alpha, 'SMITH'), jones = await officer(alpha, 'JONES');
  const id = await raise(smith);
  await acknowledge(jones, id);
  await alpha.pool.query("insert into readiness (session_id, setup, app_version, heard_at) values ($1, '{}', '1.0.0', now() - interval '11 minutes')", [smith.sessionId]);
  const [alarm] = (await get('alarms')).json().alarms;
  expect(alarm).toMatchObject({ id, lastName: 'SMITH', raisedBy: 'button', endedAt: null, responders: [{ lastName: 'JONES' }], phone: { status: 'not_heard', heardAt: expect.any(String) } });
  expect(alarm).not.toHaveProperty('phoneId');
  expect(alarm).not.toHaveProperty('accountId');
});

test('closing needs a reason, happens once, and is kept in the records with it', async () => {
  const id = await raise(await officer(alpha, 'SMITH'));
  expect((await close(id, '   a  ')).statusCode).toBe(400);
  expect((await close(id, 'x'.repeat(501))).statusCode).toBe(400);
  expect((await close(id, 'JONES is with the officer, by radio')).statusCode).toBe(204);
  expect((await close(id, 'Another reason')).json()).toEqual({ error: 'already_ended' });
  expect((await get('alarms')).json().alarms[0]).toMatchObject({ outcome: 'closed_by_administrator', endedBy: 'A. Morgan' });
  expect((await get('records')).json()).toMatchObject({ total: 1, rows: [{ lastName: 'SMITH', endedBy: 'A. Morgan', note: 'JONES is with the officer, by radio', responders: 0 }] });
});

test('records are ended alarms, newest first, 25 a page', async () => {
  const smith = await officer(alpha, 'SMITH');
  await alpha.pool.query(
    `insert into alarms (account_id, phone_id, raised_by, raised_at, ended_at, outcome, ended_by)
     select $1, gen_random_uuid(), 'volume', now() - make_interval(days => d), now() - make_interval(days => d) + interval '1 minute', 'false_alarm', $1 from generate_series(1, 27) d`, [smith.officer.id]);
  await raise(smith);
  const one = (await get('records')).json(), two = (await get('records?page=2')).json();
  expect([one.total, one.rows.length, two.rows.length]).toEqual([27, 25, 2]);
  const times = [...one.rows, ...two.rows].map((r: { raisedAt: string }) => r.raisedAt);
  expect(times).toEqual([...times].sort().reverse());
  expect(one.rows[0]).toMatchObject({ outcome: 'false_alarm', endedBy: `SMITH ${smith.officer.number}`, note: null });
  expect((await get('records?page=0')).statusCode).toBe(400);
});

test('only an administrator of the same client sees or closes an alarm', async () => {
  const theirs = await raise(await officer(beta, 'BROWN'));
  const ours = await officer(alpha, 'SMITH');
  await raise(ours);
  await cancelAlarm(ours, undefined, 'false_alarm');
  expect((await get('alarms')).json().alarms.map((a: { lastName: string }) => a.lastName)).not.toContain('BROWN');
  expect((await close(theirs, 'Not our officer')).statusCode).toBe(404);
  expect((await close('not-an-id', 'Not an alarm')).statusCode).toBe(400);
  for (const path of ['alarms', 'records']) expect((await get(path, {})).statusCode).toBe(401);
  expect((await post(app, `alarms/${theirs}/close`, { note: 'No cookie here' })).statusCode).toBe(401);
});
