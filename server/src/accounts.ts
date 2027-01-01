/** What an administrator may do to accounts and settings in their own client. Every change is recorded. */
import type pg from 'pg';
import type { AdminSession } from './administrators.ts';
import { record } from './audit.ts';
import { tx } from './db.ts';
import { notify } from './live.ts';
import { endSessions } from './officers.ts';
import { hashPassword, TEMPORARY_HOURS, temporaryPassword } from './passwords.ts';
import { linkSettings } from './platewatch.ts';
import { Refusal } from './refusal.ts';

export interface AccountInput { role: 'officer' | 'administrator'; lastName: string; displayName?: string; number?: string; email: string }
export interface AccountChange { lastName?: string; displayName?: string; number?: string; email?: string; disabled?: boolean }
export interface Settings { minAppVersion: string; recoveryName: string | null; recoveryContact: string | null }

const COLUMN = { lastName: 'last_name', displayName: 'display_name', number: 'officer_number', email: 'email' } as const;

/** Names and numbers are shown in capitals, as on a duty list. */
function tidy(field: keyof typeof COLUMN, value: string): string {
  const v = value.trim();
  if (!v) throw new Refusal(400, 'bad_request');
  return field === 'lastName' || field === 'number' ? v.toUpperCase() : v;
}

async function unique<T>(work: Promise<T>): Promise<T> {
  try {
    return await work;
  } catch (e) {
    const { code, constraint } = e as { code?: string; constraint?: string };
    if (code === '23505' && constraint === 'accounts_number') throw new Refusal(409, 'number_taken');
    if (code === '23505' && constraint === 'accounts_email') throw new Refusal(409, 'email_taken');
    throw e;
  }
}

async function lockAccount(c: pg.PoolClient, id: string): Promise<{ id: string; role: string; disabled_at: Date | null }> {
  const { rows } = await c.query('select id, role, disabled_at from accounts where id = $1 for update', [id]);
  if (!rows[0]) throw new Refusal(404, 'not_found');
  return rows[0];
}

export async function createAccount(s: AdminSession, a: AccountInput): Promise<{ id: string; temporaryPassword: string }> {
  if (s.db.client.status === 'review') throw new Refusal(403, 'under_review');
  if ((a.role === 'officer') !== (a.number !== undefined)) throw new Refusal(400, 'bad_request');
  const password = temporaryPassword();
  const hash = await hashPassword(password);
  const id = await unique(tx(s.db.pool, async (c) => {
    const { rows } = await c.query<{ id: string }>(
      `insert into accounts (role, last_name, display_name, officer_number, email, password_hash, temporary_until)
       values ($1, $2, $3, $4, $5, $6, now() + make_interval(hours => $7)) returning id`,
      [a.role, tidy('lastName', a.lastName), a.displayName ? tidy('displayName', a.displayName) : null,
        a.number === undefined ? null : tidy('number', a.number), tidy('email', a.email), hash, TEMPORARY_HOURS]);
    await record(c, { actor: s.admin.name, action: 'account_created', subject: rows[0]!.id, detail: { role: a.role } });
    return rows[0]!.id;
  }));
  return { id, temporaryPassword: password };
}

export async function changeAccount(s: AdminSession, id: string, change: AccountChange): Promise<void> {
  await unique(tx(s.db.pool, async (c) => {
    // Every administrator is locked in the same order, so two cannot disable each other at once.
    const { rows: working } = await c.query<{ id: string }>(
      `select id from (select * from accounts where role = 'administrator' order by id for update) a
        where disabled_at is null and totp_secret is not null and temporary_until is null`);
    const account = await lockAccount(c, id);
    if (change.number !== undefined && account.role !== 'officer') throw new Refusal(400, 'bad_request');

    const fields = (Object.keys(COLUMN) as (keyof typeof COLUMN)[]).filter((f) => change[f] !== undefined);
    for (const f of fields) await c.query(`update accounts set ${COLUMN[f]} = $2 where id = $1`, [id, tidy(f, change[f]!)]);
    if (fields.length) await record(c, { actor: s.admin.name, action: 'account_changed', subject: id, detail: { fields } });

    if (change.disabled === true && !account.disabled_at) {
      if (account.role === 'administrator' && !working.some((w) => w.id !== id)) throw new Refusal(409, 'last_administrator');
      await c.query('update accounts set disabled_at = now() where id = $1', [id]);
      await endSessions(c, id, 'disabled');
      await record(c, { actor: s.admin.name, action: 'account_disabled', subject: id });
    }
    if (change.disabled === false && account.disabled_at) {
      await c.query('update accounts set disabled_at = null where id = $1', [id]);
      await record(c, { actor: s.admin.name, action: 'account_enabled', subject: id });
    }
  }));
}

export async function resetPassword(s: AdminSession, id: string): Promise<{ temporaryPassword: string }> {
  const password = temporaryPassword();
  const hash = await hashPassword(password);
  await tx(s.db.pool, async (c) => {
    await lockAccount(c, id);
    await c.query('update accounts set password_hash = $2, temporary_until = now() + make_interval(hours => $3) where id = $1', [id, hash, TEMPORARY_HOURS]);
    await c.query('delete from challenges where account_id = $1', [id]);
    await endSessions(c, id, 'reset');
    await record(c, { actor: s.admin.name, action: 'password_reset', subject: id });
  });
  return { temporaryPassword: password };
}

export async function resetAuthenticator(s: AdminSession, id: string): Promise<void> {
  // Someone at an unattended computer must not be able to move sign-in to their own phone.
  if (id === s.admin.id) throw new Refusal(409, 'own_account');
  await tx(s.db.pool, async (c) => {
    if ((await lockAccount(c, id)).role !== 'administrator') throw new Refusal(404, 'not_found');
    await c.query('update accounts set totp_secret = null, totp_last_step = null where id = $1', [id]);
    await c.query('delete from challenges where account_id = $1', [id]);
    await endSessions(c, id, 'reset');
    await record(c, { actor: s.admin.name, action: 'authenticator_reset', subject: id });
  });
}

export async function listAdministrators(s: AdminSession) {
  const { rows } = await s.db.pool.query(
    `select id, coalesce(display_name, last_name) as name, email, totp_secret is not null and temporary_until is null as "signInSetUp",
            disabled_at is not null as disabled
       from accounts where role = 'administrator' order by disabled_at is not null, last_name, email`);
  return rows;
}

export async function readSettings(s: AdminSession): Promise<Settings & { licensedPlateWatch: boolean; platewatch: { setUp: boolean; on: boolean } }> {
  const { rows } = await s.db.pool.query(
    'select min_app_version as "minAppVersion", recovery_name as "recoveryName", recovery_contact as "recoveryContact" from settings');
  return { ...rows[0], licensedPlateWatch: s.db.client.licensedPlateWatch, platewatch: await linkSettings(s.db) };
}

export async function changeSettings(s: AdminSession, change: { minAppVersion?: string; recoveryName?: string; recoveryContact?: string }): Promise<void> {
  await tx(s.db.pool, async (c) => {
    await c.query(
      `update settings set min_app_version = coalesce($1, min_app_version), recovery_name = coalesce($2, recovery_name),
              recovery_contact = coalesce($3, recovery_contact)`,
      [change.minAppVersion ?? null, change.recoveryName ?? null, change.recoveryContact ?? null]);
    await record(c, { actor: s.admin.name, action: 'settings_changed', detail: { fields: Object.keys(change), ...(change.minAppVersion ? { minAppVersion: change.minAppVersion } : {}) } });
    await notify(c, { kind: 'settings', clientId: s.db.client.id });
  });
}
