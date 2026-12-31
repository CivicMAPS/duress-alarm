/**
 * A whole shift signing on in the same moment, against a server that is already running
 * (.github/workflows/aws.yml limits it to the size used on AWS). Fails if anyone would be turned
 * away, or if a quick request, such as an alarm will be, has to wait behind the sign-ons.
 *
 *   DATABASE_URL=… node test/shift.ts http://localhost:8787
 */
import { once } from 'node:events';
import WebSocket from 'ws';
import { createClient } from '../src/clients.ts';
import { openDatabase } from '../src/db.ts';
import { hashPassword } from '../src/passwords.ts';

const OFFICERS = 100;
/** The app gives up after 20 seconds (DuressApp.kt). */
const SIGN_ON_MS = 18_000;
const QUICK_MS = 1_000;

const server = process.argv[2]!;
const db = await openDatabase(process.env.DATABASE_URL);
const code = `SHIFT-${Date.now() % 1e6}`;
const { pool } = await db.forClient((await createClient(db, { code, name: 'Shift', timeZone: 'Australia/Brisbane' })).id);
const password = 'a long test password';
await pool.query(
  `insert into accounts (role, last_name, officer_number, email, password_hash)
   select 'officer', 'TEST', n::text, 't' || n || '@example.gov.au', $1 from generate_series(1, $2::int) n`, [await hashPassword(password), OFFICERS]);

let busy = true;
let slowest = 0;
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
  const r = await fetch(`${server}/api/officer/sign-on`, {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ code, login: String(i + 1), password, appVersion: '1.0.0' }),
  });
  if (!r.ok) throw new Error(`Sign on refused: ${r.status}`);
  const { token } = await r.json() as { token: string };
  const phone = new WebSocket(`${server.replace('http', 'ws')}/api/officer/live`, { headers: { authorization: `Bearer ${token}` } });
  await once(phone, 'message');
  phone.terminate();
  return Date.now() - t;
}));
busy = false;
await quick;
await db.close();
const last = Math.max(...times);
console.log(`${OFFICERS} officers signed on and connected within ${last} ms. Slowest quick request: ${slowest} ms.`);
if (last > SIGN_ON_MS || slowest > QUICK_MS) process.exit(1);
