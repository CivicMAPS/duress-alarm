import { randomBytes } from 'node:crypto';
import pg from 'pg';
import { afterAll } from 'vitest';
import { openDatabase, type Database } from '../src/db.ts';
import type { ClientDb } from '../src/clients.ts';

const ADMIN_URL = process.env.DURESS_TEST_DATABASE_URL ?? 'postgres://duress:duress@localhost:5432/postgres';

/** A new empty database for one test file, dropped at the end. */
export async function freshDatabase(): Promise<{ url: string; db: Database }> {
  const name = `duress_test_${randomBytes(6).toString('hex')}`;
  const admin = new pg.Client({ connectionString: ADMIN_URL });
  await admin.connect();
  await admin.query(`create database ${name}`);
  const url = new URL(ADMIN_URL);
  url.pathname = `/${name}`;
  const db = await openDatabase(url.href);
  afterAll(async () => {
    await db.close();
    await admin.query(`drop database ${name} with (force)`);
    await admin.end();
  });
  return { url: url.href, db };
}

export interface NewAccount {
  role?: 'officer' | 'administrator'; lastName?: string; number?: string | null; email?: string;
  passwordHash?: string; temporaryUntil?: Date | null;
}

/** Insert an account directly, without going through the rules under test. */
export async function addAccount(c: ClientDb, a: NewAccount): Promise<string> {
  const role = a.role ?? 'officer';
  const { rows } = await c.pool.query<{ id: string }>(
    `insert into accounts (role, last_name, officer_number, email, password_hash, temporary_until)
     values ($1, $2, $3, $4, $5, $6) returning id`,
    [role, a.lastName ?? 'SMITH', role === 'officer' ? a.number ?? '4821' : null,
      a.email ?? `${randomBytes(4).toString('hex')}@example.gov.au`, a.passwordHash ?? 'x', a.temporaryUntil ?? null],
  );
  return rows[0]!.id;
}

/** Reset a password as an administrator would, at the worst moment: while `act` is still checking the old one. */
export async function resetDuring<T>(c: ClientDb, accountId: string, passwordHash: string, act: () => Promise<T>): Promise<T> {
  const other = await c.pool.connect();
  try {
    await other.query('begin');
    await other.query("update accounts set password_hash = $2, temporary_until = now() + interval '1 hour' where id = $1", [accountId, passwordHash]);
    let answered = false;
    const result = act().finally(() => { answered = true; });
    const pid = (await other.query('select pg_backend_pid() as pid')).rows[0].pid;
    // Not on `other`: inside a transaction this view does not change.
    const blocked = async () => (await c.pool.query('select 1 from pg_stat_activity where $1 = any(pg_blocking_pids(pid))', [pid])).rowCount;
    while (!answered && !(await blocked())) await new Promise((r) => setTimeout(r, 10));
    await other.query('commit');
    return await result;
  } finally {
    other.release();
  }
}
