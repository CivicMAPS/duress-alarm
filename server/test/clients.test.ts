import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, expect, test } from 'vitest';
import { buildApp } from '../src/app.ts';
import { createClient, findClientByCode, type Client } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import { openDatabase, type Database } from '../src/db.ts';
import { addAccount, freshDatabase } from './helpers.ts';

let db: Database, url: string, alpha: Client, bravo: Client, app: FastifyInstance;
beforeAll(async () => {
  ({ db, url } = await freshDatabase());
  alpha = await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' });
  bravo = await createClient(db, { code: 'BRAVO', name: 'Bravo', timeZone: 'Australia/Brisbane' });
  app = await buildApp(db, testConfig());
});
afterAll(() => app.close());

test('each client has its own schema', async () => {
  await addAccount(await db.forClient(alpha.id), { number: '100' });
  const { rows } = await (await db.forClient(bravo.id)).pool.query('select count(*)::int as n from accounts');
  expect(rows[0].n).toBe(0);
});

test('the code is matched without regard to case', async () => {
  expect((await findClientByCode(db, 'alpha'))?.client.id).toBe(alpha.id);
  expect(await findClientByCode(db, 'NOBODY')).toBeNull();
});

test('a used or badly formed code is refused', async () => {
  const like = { name: 'X', timeZone: 'Australia/Brisbane' };
  await expect(createClient(db, { ...like, code: 'alpha' })).rejects.toThrow(/already used/);
  await expect(createClient(db, { ...like, code: 'A B' })).rejects.toThrow(/code/);
  await expect(createClient(db, { ...like, code: 'GOOD', timeZone: 'Nowhere/Town' })).rejects.toThrow(/time zone/);
});

test('two servers starting together both succeed', async () => {
  const both = await Promise.all([openDatabase(url), openDatabase(url)]);
  await Promise.all(both.map((d) => d.close()));
});

test('a change to a client is seen without a restart', async () => {
  await db.control.query("update clients set status = 'review' where id = $1", [bravo.id]);
  expect((await db.forClient(bravo.id)).client.status).toBe('review');
});

test('audit rows cannot be changed or removed', async () => {
  const { pool } = await db.forClient(alpha.id);
  await pool.query("insert into audit (actor, action) values ('test', 'started')");
  await expect(pool.query("update audit set action = 'x'")).rejects.toThrow(/read-only/);
  await expect(pool.query('delete from audit')).rejects.toThrow(/read-only/);
  await expect(pool.query('truncate audit')).rejects.toThrow(/read-only/);
});

test('health needs the database', async () => {
  expect((await app.inject('/api/health')).statusCode).toBe(200);
  const lost = await openDatabase(url);
  const other = await buildApp(lost, testConfig());
  await lost.close();
  expect((await other.inject('/api/health')).statusCode).toBe(503);
  await other.close();
});

test('the caller address is believed only from the load balancer', async () => {
  const behind = await buildApp(db, testConfig({ trustedProxies: '10.0.0.0/16' }));
  behind.get('/ip', async (req) => req.ip);
  const headers = { 'x-forwarded-for': '198.51.100.9, 203.0.113.7' };
  expect((await behind.inject({ url: '/ip', headers, remoteAddress: '10.0.1.5' })).body).toBe('203.0.113.7');
  expect((await behind.inject({ url: '/ip', headers, remoteAddress: '192.0.2.1' })).body).toBe('192.0.2.1');
  await behind.close();
});
