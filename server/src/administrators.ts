import { randomBytes } from 'node:crypto';
import type { FastifyRequest } from 'fastify';
import { record } from './audit.ts';
import { findClientByCode, type ClientDb } from './clients.ts';
import type { Config } from './config.ts';
import { tx, type Database } from './db.ts';
import type { Limits } from './limits.ts';
import { checkedHash, savePassword } from './officers.ts';
import { verifyOrBurn } from './passwords.ts';
import { Refusal } from './refusal.ts';
import { clientIdOf, hashToken, issueToken } from './tokens.ts';
import { matchTotp, openSealed, otpauthUri, seal } from './totp.ts';

export const COOKIE = '__Host-duress';
const WRONG_CODES = 5;

export type NextStep = 'password' | 'enrol' | 'code';
export interface Administrator { id: string; name: string; email: string }
export interface AdminSession { db: ClientDb; sessionId: string; admin: Administrator }

interface AccountRow {
  id: string; last_name: string; display_name: string | null; email: string; password_hash: string;
  temporary_until: Date | null; disabled_at: Date | null; totp_secret: string | null; totp_last_step: string | null;
}
const nameOf = (a: Pick<AccountRow, 'display_name' | 'last_name'>) => a.display_name ?? a.last_name;
const nextStep = (a: AccountRow): NextStep => (a.temporary_until ? 'password' : a.totp_secret ? 'code' : 'enrol');

/** Signs an administrator in, one step at a time. A challenge carries the attempt between steps. */
export class AdminSignIn {
  #db: Database;
  #limits: Limits;
  #key: Buffer;
  constructor(db: Database, limits: Limits, config: Config) {
    this.#db = db;
    this.#limits = limits;
    this.#key = config.secretKey;
  }

  async start(s: { code: string; email: string; password: string; address: string }): Promise<{ challenge: string; next: NextStep }> {
    const limitKey = `${s.code.trim()} ${s.email.trim()}`;
    await this.#limits.check(s.address, limitKey);
    const client = await findClientByCode(this.#db, s.code);
    const account = client ? (await client.pool.query<AccountRow>(
      "select * from accounts where role = 'administrator' and lower(email) = lower($1)", [s.email.trim()])).rows[0] : undefined;
    const right = await verifyOrBurn(s.password, account?.password_hash);
    const expired = !!account?.temporary_until && account.temporary_until < new Date();
    if (!client || !account || !right || account.disabled_at || expired) {
      await this.#limits.failed(s.address, limitKey);
      throw new Refusal(401, 'wrong_details');
    }
    const { token, hash } = issueToken(client.client.id);
    await client.pool.query('delete from challenges where expires_at < now()');
    // A reset during the check above has already ended every attempt, so it must not be followed by a new one.
    const begun = await client.pool.query(
      `with still as (select id from accounts where id = $1 and password_hash = $3 for update)
       insert into challenges (account_id, token_hash, expires_at) select id, $2, now() + interval '5 minutes' from still`, [account.id, hash, account.password_hash]);
    if (!begun.rowCount) throw new Refusal(401, 'wrong_details');
    return { challenge: token, next: nextStep(account) };
  }

  /** The attempt behind a challenge, if it is still open and ready for `step`. */
  async #attempt(challenge: string, step: NextStep | null) {
    const clientId = clientIdOf(challenge);
    const known = clientId && (await this.#db.control.query('select 1 from clients where id = $1', [clientId])).rowCount;
    if (!clientId || !known) throw new Refusal(401, 'start_again');
    const client = await this.#db.forClient(clientId);
    const { rows } = await client.pool.query<AccountRow & { challenge_id: string; pending_totp_secret: string | null }>(
      `select a.*, c.id as challenge_id, c.pending_totp_secret from challenges c join accounts a on a.id = c.account_id
        where c.token_hash = $1 and c.expires_at > now() and c.wrong_codes < $2 and a.disabled_at is null`, [hashToken(challenge), WRONG_CODES]);
    const row = rows[0];
    if (!row) throw new Refusal(401, 'start_again');
    if (step && nextStep(row) !== step) throw new Refusal(409, 'wrong_step', { next: nextStep(row) });
    return { client, row };
  }

  async newPassword(challenge: string, next: string): Promise<{ next: NextStep }> {
    const { client, row } = await this.#attempt(challenge, 'password');
    // The old password is not at hand here, so compare the new one with its hash.
    const same = await verifyOrBurn(next, row.password_hash);
    const hash = await checkedHash(next, same ? next : '');
    await tx(client.pool, async (c) => {
      if (!(await savePassword(c, row, hash, nameOf(row)))) throw new Refusal(401, 'start_again');
    });
    return { next: row.totp_secret ? 'code' : 'enrol' };
  }

  async enrol(challenge: string): Promise<{ otpauthUri: string }> {
    const { client, row } = await this.#attempt(challenge, 'enrol');
    // Asking twice gives the same secret, so reloading the page does not break a scanned code.
    const secret = row.pending_totp_secret ? openSealed(this.#key, row.pending_totp_secret) : randomBytes(20);
    if (!row.pending_totp_secret) await client.pool.query('update challenges set pending_totp_secret = $2 where id = $1', [row.challenge_id, seal(this.#key, secret)]);
    return { otpauthUri: otpauthUri(secret, row.email) };
  }

  async verify(challenge: string, code: string): Promise<string> {
    const { client, row } = await this.#attempt(challenge, null);
    const step = nextStep(row);
    if (step === 'password' || (step === 'enrol' && !row.pending_totp_secret)) throw new Refusal(409, 'wrong_step', { next: step });
    await this.#limits.checkCodes(row.id);
    const { token, hash } = issueToken(client.client.id);
    const right = await tx(client.pool, async (c) => {
      const now = (await c.query<AccountRow>('select * from accounts where id = $1 for update', [row.id])).rows[0]!;
      if (now.disabled_at || nextStep(now) !== step) throw new Refusal(401, 'start_again');
      const used = matchTotp(openSealed(this.#key, now.totp_secret ?? row.pending_totp_secret!), code, Date.now(), now.totp_last_step === null ? null : Number(now.totp_last_step));
      if (used === null) return false;
      const open = await c.query('delete from challenges where id = $1 and wrong_codes < $2', [row.challenge_id, WRONG_CODES]);
      if (!open.rowCount) throw new Refusal(401, 'start_again');
      await c.query('update accounts set totp_secret = coalesce(totp_secret, $2), totp_last_step = $3 where id = $1', [row.id, row.pending_totp_secret, used]);
      if (step === 'enrol') await record(c, { actor: nameOf(row), action: 'authenticator_set_up', subject: row.id });
      await c.query("insert into sessions (account_id, role, token_hash) values ($1, 'administrator', $2)", [row.id, hash]);
      return true;
    });
    if (!right) {
      await client.pool.query('update challenges set wrong_codes = wrong_codes + 1 where id = $1', [row.challenge_id]);
      await this.#limits.codeFailed(row.id);
      throw new Refusal(401, 'wrong_code');
    }
    return token;
  }
}

export async function requireAdministrator(db: Database, req: FastifyRequest): Promise<AdminSession> {
  const token = req.cookies[COOKIE] ?? '';
  const clientId = clientIdOf(token);
  const known = clientId && (await db.control.query('select 1 from clients where id = $1', [clientId])).rowCount;
  if (!clientId || !known) throw new Refusal(401, 'not_signed_in');
  const client = await db.forClient(clientId);
  const { rows } = await client.pool.query(
    `select s.id as session_id, s.ended_at, a.id, a.last_name, a.display_name, a.email,
            s.last_seen_at < now() - interval '30 minutes' or s.started_at < now() - interval '12 hours' as over
       from sessions s join accounts a on a.id = s.account_id where s.token_hash = $1 and s.role = 'administrator'`, [hashToken(token)]);
  const row = rows[0];
  if (!row) throw new Refusal(401, 'not_signed_in');
  if (row.ended_at) throw new Refusal(401, 'signed_out');
  if (row.over) {
    await client.pool.query("update sessions set ended_at = now(), ended_reason = 'expired' where id = $1 and ended_at is null", [row.session_id]);
    throw new Refusal(401, 'signed_out');
  }
  // The page refreshes itself. That must not keep an unattended computer signed in.
  if (!req.headers['x-automatic']) await client.pool.query("update sessions set last_seen_at = now() where id = $1 and last_seen_at < now() - interval '30 seconds'", [row.session_id]);
  return { db: client, sessionId: row.session_id, admin: { id: row.id, name: nameOf(row), email: row.email } };
}
