import { randomUUID } from 'node:crypto';
import type pg from 'pg';
import type { Database } from './db.ts';

export interface Client {
  id: string;
  code: string;
  name: string;
  timeZone: string;
  /** `review`: no new accounts or optional extras. Alarms and sign-on always keep working. */
  status: 'active' | 'review';
  licensedPlateWatch: boolean;
}

export interface ClientDb { client: Client; pool: pg.Pool }

export const CLIENT_COLUMNS = 'id, code, name, time_zone, status, licensed_platewatch';

export const clientFromRow = (r: Record<string, any>): Client => ({
  id: r.id, code: r.code, name: r.name, timeZone: r.time_zone, status: r.status, licensedPlateWatch: r.licensed_platewatch,
});

/** `finish`: a client that was left without an administrator, because making it failed part way, is completed. */
export async function createClient(db: Database, input: { code: string; name: string; timeZone: string }, finish = false): Promise<Client> {
  const code = input.code.trim().toUpperCase();
  if (!/^[A-Z0-9-]{3,20}$/.test(code)) throw new Error('A code is 3 to 20 letters, digits or hyphens.');
  if (!input.name.trim()) throw new Error('The client needs a name.');
  try {
    new Intl.DateTimeFormat('en-AU', { timeZone: input.timeZone });
  } catch {
    throw new Error(`Unknown time zone: ${input.timeZone}`);
  }
  const id = randomUUID();
  const { rows } = await db.control.query(
    `insert into clients (id, code, name, time_zone) values ($1, $2, $3, $4) on conflict (code) do nothing returning ${CLIENT_COLUMNS}`,
    [id, code, input.name.trim(), input.timeZone],
  );
  if (!rows[0]) {
    const done = finish ? await finishClient(db, code, input) : null;
    if (!done) throw new Error(`The code ${code} is already used.`);
    return done;
  }
  await db.prepareClient(id);
  return clientFromRow(rows[0]);
}

export async function findClientByCode(db: Database, code: string): Promise<ClientDb | null> {
  const { rows } = await db.control.query<{ id: string }>('select id from clients where code = $1', [code.trim().toUpperCase()]);
  return rows[0] ? db.forClient(rows[0].id) : null;
}

async function finishClient(db: Database, code: string, input: { name: string; timeZone: string }): Promise<Client | null> {
  const { client, pool } = (await findClientByCode(db, code))!;
  await db.prepareClient(client.id);
  if ((await pool.query("select 1 from accounts where role = 'administrator' limit 1")).rowCount) return null;
  const { rows } = await db.control.query(
    `update clients set name = $2, time_zone = $3 where id = $1 returning ${CLIENT_COLUMNS}`, [client.id, input.name.trim(), input.timeZone]);
  return clientFromRow(rows[0]);
}
