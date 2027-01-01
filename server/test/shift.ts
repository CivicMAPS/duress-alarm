/**
 * A whole shift signing on in the same moment, against a server that is already running
 * (.github/workflows/aws.yml limits it to the size used on AWS). Fails if anyone would be turned
 * away, if a quick request has to wait behind the sign-ons, or if an alarm is slow to reach any phone:
 * one raised while they sign on, one when all of them are connected, and one while 20 responders to
 * two others send their positions.
 *
 *   DATABASE_URL=… node test/shift.ts http://localhost:8787
 */
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import WebSocket from 'ws';
import { createClient } from '../src/clients.ts';
import { openDatabase } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';

const OFFICERS = 100;
/** The app gives up after 20 seconds (DuressApp.kt). */
const SIGN_ON_MS = 18_000;
const QUICK_MS = 1_000;
const ALARM_MS = 2_000;
const RESPONDERS = 20;
const POSITION_MS = 3_000;

const server = process.argv[2]!;
const db = await openDatabase(process.env.DATABASE_URL);
const code = `SHIFT-${Date.now() % 1e6}`;
const { pool } = await db.forClient((await createClient(db, { code, name: 'Shift', timeZone: 'Australia/Brisbane' })).id);
const password = 'a long test password';
await pool.query(
  `insert into accounts (role, last_name, officer_number, email, password_hash)
   select 'officer', 'TEST', n::text, 't' || n || '@example.gov.au', $1 from generate_series(1, $2::int) n`, [await hashPassword(password), OFFICERS]);

const call = (path: string, payload: object, token?: string) => fetch(`${server}/api/officer/${path}`, {
  method: 'POST', body: JSON.stringify(payload), headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
});
interface Phone { token: string; ws: WebSocket; seen: Map<string, number>; positions: number }
const phones: Phone[] = [];
let latest = '';
/** Raises an alarm and returns how long the slowest phone then connected took to hear of it. */
async function alarm(from: Phone): Promise<number> {
  const t = Date.now();
  const others = phones.filter((p) => p !== from);
  const r = await call('alarms', { phoneId: randomUUID(), by: 'button' }, from.token);
  if (!r.ok) throw new Error(`Alarm refused: ${r.status}`);
  const { alarm: { id } } = await r.json() as { alarm: { id: string } };
  latest = id;
  while (!others.every((p) => p.seen.has(id))) {
    if (Date.now() - t > 10 * ALARM_MS) throw new Error('An alarm did not reach every phone.');
    await new Promise((done) => setTimeout(done, 5));
  }
  return Math.max(...others.map((p) => p.seen.get(id)!)) - t;
}

let busy = true;
let slowest = 0;
let during = Promise.resolve(0);
const quick = (async () => {
  while (busy) {
    const t = Date.now();
    if (!(await fetch(`${server}/api/health`)).ok) throw new Error('Not healthy during the sign-ons.');
    slowest = Math.max(slowest, Date.now() - t);
    await new Promise((r) => setTimeout(r, 50));
  }
})();
const times = await Promise.all(Array.from({ length: OFFICERS }, async (_, i) => {
  const t = Date.now();
  const r = await call('sign-on', { code, login: String(i + 1), password, appVersion: '1.0.0' });
  if (!r.ok) throw new Error(`Sign on refused: ${r.status}`);
  const { token } = await r.json() as { token: string };
  const phone: Phone = { token, seen: new Map(), positions: 0, ws: new WebSocket(`${server.replace('http', 'ws')}/api/officer/live`, { headers: { authorization: `Bearer ${token}` } }) };
  phone.ws.on('message', (data) => {
    const m = JSON.parse(String(data));
    if (m.type === 'alarms') for (const a of m.alarms) if (!phone.seen.has(a.id)) phone.seen.set(a.id, Date.now());
    if (m.type === 'positions' && m.alarms.some((a: { officer: unknown }) => a.officer)) phone.positions++;
  });
  await once(phone.ws, 'message');
  if (phones.push(phone) === OFFICERS / 2) during = alarm(phone);
  return Date.now() - t;
}));
busy = false;
await quick;
const alarms = [await during, await alarm(phones[0]!)];
const responders = phones.slice(1, 1 + RESPONDERS);
await Promise.all(responders.map((p) => call(`alarms/${latest}/acknowledge`, {}, p.token)));
// In the open ocean. They do not all send in the same moment.
const sending = [phones[0]!, ...responders].map((p, i) => setTimeout(function send() {
  p.ws.send(JSON.stringify({ type: 'position', lat: 0.001 * i, lon: 0.001, accuracy: 8, age: 0 }));
  sending[i] = setTimeout(send, POSITION_MS);
}, i * POSITION_MS / RESPONDERS));
await new Promise((done) => setTimeout(done, 2 * POSITION_MS));
alarms.push(await alarm(phones.at(-1)!));
await new Promise((done) => setTimeout(done, POSITION_MS));
for (const t of sending) clearTimeout(t);
const fewest = Math.min(...phones.map((p) => p.positions));
for (const p of phones) p.ws.terminate();
await db.close();
const last = Math.max(...times);
console.log(`${OFFICERS} officers signed on and connected within ${last} ms. Slowest quick request: ${slowest} ms. Alarms reached every phone in ${alarms.join(', ')} ms. Every phone had at least ${fewest} position messages in ${3 * POSITION_MS / 1000} s.`);
if (last > SIGN_ON_MS || slowest > QUICK_MS || Math.max(...alarms) > ALARM_MS || fewest < 5) process.exit(1);
