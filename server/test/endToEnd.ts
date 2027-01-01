/**
 * A real server with two officers, for the Android app's end-to-end test (android/end-to-end.sh).
 * Prints its address, and one more for looking at it from the administrator's side. Runs until its
 * input closes, then removes its database.
 */
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { randomBytes } from 'node:crypto';
import pg from 'pg';
import { buildApp } from '../src/app.ts';
import { createClient } from '../src/clients.ts';
import { testConfig } from '../src/config.ts';
import { openDatabase } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';
import { listPhones } from '../src/readiness.ts';

const ADMIN_URL = process.env.DURESS_TEST_DATABASE_URL ?? 'postgres://duress:duress@localhost:5432/postgres';
const name = `duress_e2e_${randomBytes(6).toString('hex')}`;
const owner = new pg.Client({ connectionString: ADMIN_URL });
// It sits idle, and must not end the server when the database goes away.
owner.on('error', () => undefined);
await owner.connect();
await owner.query(`create database ${name}`);
const address = new URL(ADMIN_URL);
address.pathname = `/${name}`;
const db = await openDatabase(address.href);
const client = await db.forClient((await createClient(db, { code: 'EXAMPLE', name: 'Example Council', timeZone: 'Australia/Brisbane' })).id);
await client.pool.query(
  `insert into accounts (role, last_name, officer_number, email, password_hash, temporary_until) values
     ('officer', 'SMITH', '4821', 'smith@example.gov.au', $1, now() + interval '1 hour'), ('officer', 'JONES', '3307', 'jones@example.gov.au', $1, now() + interval '1 hour')`,
  [await hashPassword('temporary password')]);

/** Stands in for Google. */
const config = testConfig({ router: async () => ({ seconds: 360, metres: 1_400, line: '??_ibE_ibE', walk: false }) });
let app = await buildApp(db, config);
await app.listen({ port: 0, host: '127.0.0.1' });
const port = (app.server.address() as AddressInfo).port;

const look = createServer(async (req, reply) => {
  if (req.url === '/restart' || req.url === '/stop') await app.close();
  if (req.url === '/restart' || req.url === '/start') {
    app = await buildApp(db, config);
    await app.listen({ port, host: '127.0.0.1' });
  }
  if (req.url === '/positions') return reply.end(String((await client.pool.query('select count(*)::int as n from positions')).rows[0].n));
  if (req.url === '/routes') return reply.end(String((await client.pool.query('select count(*)::int as n from routes')).rows[0].n));
  const phone = (await listPhones(client, '4821', 1)).rows[0]!;
  reply.end([phone.status, ...phone.problems].join(' '));
}).listen(0, '127.0.0.1', () => console.log(`http://localhost:${port}/ http://localhost:${(look.address() as AddressInfo).port}/`));

process.stdin.resume().on('end', async () => {
  look.close();
  await app.close();
  await db.close();
  await owner.query(`drop database ${name} with (force)`);
  await owner.end();
});
