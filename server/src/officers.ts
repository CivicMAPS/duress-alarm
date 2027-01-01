import type { FastifyRequest } from 'fastify';
import { hasActiveAlarm } from './alarms.ts';
import { record } from './audit.ts';
import { findClientByCode, type ClientDb } from './clients.ts';
import { tx, type Database, type Queryable } from './db.ts';
import { notify } from './live.ts';
import type { Limits } from './limits.ts';
import { hashPassword, passwordProblem, verifyOrBurn } from './passwords.ts';
import { Refusal } from './refusal.ts';
import { clientIdOf, hashToken, issueToken } from './tokens.ts';

export interface Officer { id: string; lastName: string; number: string }
export type EndReason = 'signed_off' | 'replaced' | 'reset' | 'disabled' | 'expired';
export interface OfficerSession { db: ClientDb; sessionId: string; officer: Officer }

interface AccountRow {
  id: string; last_name: string; officer_number: string; password_hash: string;
  temporary_until: Date | null; disabled_at: Date | null;
}
const officerFrom = (r: { id: string; last_name: string; officer_number: string }): Officer =>
  ({ id: r.id, lastName: r.last_name, number: r.officer_number });

export interface SignOn { code: string; login: string; password: string; newPassword?: string; address: string }

export async function signOn(db: Database, limits: Limits, s: SignOn): Promise<{ token: string; client: ClientDb; officer: Officer }> {
  const login = s.login.trim();
  const limitKey = `${s.code.trim()} ${login}`;
  await limits.check(s.address, limitKey);

  const client = await findClientByCode(db, s.code);
  const account = client ? (await client.pool.query<AccountRow>(
    `select * from accounts where role = 'officer' and (upper(officer_number) = upper($1) or lower(email) = lower($1))`, [login])).rows[0] : undefined;
  const right = await verifyOrBurn(s.password, account?.password_hash);
  const expired = !!account?.temporary_until && account.temporary_until < new Date();
  if (!client || !account || !right || account.disabled_at || expired) {
    await limits.failed(s.address, limitKey);
    throw new Refusal(401, 'wrong_details');
  }

  let newHash: string | undefined;
  if (account.temporary_until) {
    if (s.newPassword === undefined) throw new Refusal(409, 'new_password_needed');
    newHash = await checkedHash(s.newPassword, s.password);
  }
  const { token, hash } = issueToken(client.client.id);
  await tx(client.pool, async (c) => {
    // Sign-ons to one account take turns here. Whatever changed while the password was checked wins.
    const now = (await c.query<AccountRow>('select * from accounts where id = $1 for update', [account.id])).rows[0]!;
    if (now.disabled_at || now.password_hash !== account.password_hash) throw new Refusal(401, 'wrong_details');
    if (newHash) await savePassword(c, account, newHash, account.officer_number);
    await endSessions(c, account.id, 'replaced');
    await c.query("insert into sessions (account_id, role, token_hash) values ($1, 'officer', $2)", [account.id, hash]);
  });
  return { token, client, officer: officerFrom(account) };
}

export async function checkedHash(next: string, last: string): Promise<string> {
  const message = passwordProblem(next) ?? (next === last ? 'Choose a password you have not just used.' : null);
  if (message) throw new Refusal(400, 'password_rule', { message });
  return hashPassword(next);
}

/**
 * Replace the password that was checked, `was`. False if it is no longer the account's password: a
 * reset that happened meanwhile must win, or its temporary password would not work.
 */
export async function savePassword(q: Queryable, was: { id: string; password_hash: string }, hash: string, actor: string): Promise<boolean> {
  const saved = await q.query('update accounts set password_hash = $3, temporary_until = null where id = $1 and password_hash = $2 and disabled_at is null', [was.id, was.password_hash, hash]);
  if (saved.rowCount) await record(q, { actor, action: 'password_changed', subject: was.id });
  return !!saved.rowCount;
}

/** End every open session of an account, and tell its phones. */
export async function endSessions(q: Queryable, accountId: string, reason: EndReason): Promise<void> {
  const { rows } = await q.query<{ id: string }>(
    'update sessions set ended_at = now(), ended_reason = $2 where account_id = $1 and ended_at is null returning id', [accountId, reason]);
  for (const { id } of rows) await notify(q, { kind: 'ended', sessionId: id });
}

/** The officer behind a token, even when the session has ended. */
async function findSession(db: Database, req: FastifyRequest) {
  const token = /^Bearer (\S+)$/.exec(req.headers.authorization ?? '')?.[1] ?? '';
  const clientId = clientIdOf(token);
  const known = clientId && (await db.control.query('select 1 from clients where id = $1', [clientId])).rowCount;
  if (!clientId || !known) throw new Refusal(401, 'not_signed_on');
  const client = await db.forClient(clientId);
  const { rows } = await client.pool.query(
    `select s.id as session_id, s.ended_at, s.ended_reason, a.id, a.last_name, a.officer_number
       from sessions s join accounts a on a.id = s.account_id where s.token_hash = $1 and s.role = 'officer'`, [hashToken(token)]);
  if (!rows[0]) throw new Refusal(401, 'not_signed_on');
  return { client, row: rows[0] };
}

export async function requireOfficer(db: Database, req: FastifyRequest): Promise<OfficerSession> {
  const { client, row } = await findSession(db, req);
  if (row.ended_at) throw new Refusal(401, 'signed_off', { reason: row.ended_reason, at: row.ended_at.toISOString() });
  return { db: client, sessionId: row.session_id, officer: officerFrom(row) };
}

export async function signOff(db: Database, req: FastifyRequest): Promise<void> {
  const { client, row } = await findSession(db, req);
  await tx(client.pool, async (c) => {
    // Colleagues are responding, so this phone must stay able to hear them and to cancel.
    if (!row.ended_at && await hasActiveAlarm(c, row.id)) throw new Refusal(409, 'own_alarm');
    await c.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where id = $1 and ended_at is null", [row.session_id]);
  });
}

export async function changePassword(s: OfficerSession, limits: Limits, address: string, password: string, next: string): Promise<void> {
  await limits.check(address, s.officer.id);
  const was = (await s.db.pool.query<{ id: string; password_hash: string }>('select id, password_hash from accounts where id = $1', [s.officer.id])).rows[0]!;
  if (!(await verifyOrBurn(password, was.password_hash))) {
    await limits.failed(address, s.officer.id);
    throw new Refusal(403, 'wrong_details');
  }
  const hash = await checkedHash(next, password);
  await tx(s.db.pool, async (c) => {
    if (!(await savePassword(c, was, hash, s.officer.number))) throw new Refusal(403, 'wrong_details');
  });
}

export async function minAppVersion(c: ClientDb): Promise<string> {
  return (await c.pool.query<{ v: string }>('select min_app_version as v from settings')).rows[0]!.v;
}
