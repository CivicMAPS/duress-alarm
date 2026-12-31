import net, { type AddressInfo } from 'node:net';
import { afterAll, beforeAll, expect, test } from 'vitest';
import { openDatabase, tx, type Database } from '../src/db.ts';
import { freshDatabase } from './helpers.ts';

let direct: Database, db: Database, proxy: net.Server;
const sockets = new Set<net.Socket>();

/** Existing connections go silent without closing, as when a database host dies. New ones work. */
const freeze = () => { for (const s of sockets) { s.unpipe(); s.pause(); } sockets.clear(); };

beforeAll(async () => {
  const fresh = await freshDatabase();
  direct = fresh.db;
  const real = new URL(fresh.url);
  proxy = net.createServer((near) => {
    const far = net.connect(Number(real.port || 5432), real.hostname);
    for (const s of [near, far]) { sockets.add(s); s.on('error', () => undefined); }
    near.pipe(far); far.pipe(near);
  });
  await new Promise<void>((r) => { proxy.listen(0, '127.0.0.1', r); });
  const url = new URL(fresh.url);
  url.hostname = '127.0.0.1';
  url.port = String((proxy.address() as AddressInfo).port);
  db = await openDatabase(url.href);
});
afterAll(async () => { await db.close(); proxy.close(); });

test('losing the connection during a change fails that change, not the server', async () => {
  await expect(tx(db.control, async (c) => {
    const { pid } = (await c.query('select pg_backend_pid() as pid')).rows[0];
    await direct.control.query('select pg_terminate_backend($1)', [pid]);
    await new Promise((r) => setTimeout(r, 100));
    await c.query('select 1');
  })).rejects.toThrow();
  expect((await db.control.query('select 1 as one')).rows[0].one).toBe(1);
});

test('silent connections are given up and replaced', async () => {
  const all = () => Promise.allSettled(Array.from({ length: 4 }, () => db.control.query('select pg_sleep(0.05)')));
  await all();
  freeze();
  const stuck = [...await all(), ...await Promise.allSettled([tx(db.control, (c) => c.query('select 1'))])];
  expect(stuck.slice(0, 4).every((r) => r.status === 'rejected')).toBe(true);
  const started = Date.now();
  await db.control.query('select 1');
  expect(Date.now() - started).toBeLessThan(1_000);
}, 15_000);
