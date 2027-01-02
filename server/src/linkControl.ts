/**
 * Making and removing the link to PlateWatch (docs/contracts/platewatch-link-control.md).
 * What was asked is saved first. PlateWatch is told after that, as often as it takes, so a restart or
 * a lost answer leaves no key behind on either side.
 */
import { createHash, randomBytes } from 'node:crypto';
import type pg from 'pg';
import { lockAlarms } from './alarms.ts';
import { record } from './audit.ts';
import type { ClientDb } from './clients.ts';
import type { Config } from './config.ts';
import { tx, type Database } from './db.ts';
import { Refusal } from './refusal.ts';
import { openSealed, seal } from './totp.ts';

export interface Link { link_id: string; url: string; key_sealed: string; state: 'linking' | 'linked' | 'unlinking'; settles_at: Date | null }
/** Who asked, for the record of changes. */
export interface Asked { actor: string; operatorId?: string; reason: string }
export interface LinkStatus {
  state: 'not_linked' | Link['state']; linkId: string | null; council: string | null; branch: string | null; since: string | null;
  sharing: boolean; lastContactAt: string | null; waitingFor: 'platewatch' | 'shared_alarm' | null; openSharedAlarms: number;
  problem: 'platewatch_unreachable' | 'key_refused' | 'platewatch_refused' | null;
}

const PLACE = /\/api\/duress-link\/([a-z0-9-]+)\/([a-z0-9-]+)$/;
const ROW = 'link_id, url, key_sealed, state, settles_at';
/** What PlateWatch is given in place of the key. */
export const keyHash = (key: string) => createHash('sha256').update(key).digest('hex');
const keyOf = (config: Pick<Config, 'secretKey'>, link: Pick<Link, 'key_sealed'>) => openSealed(config.secretKey, link.key_sealed).toString();

/** One request to PlateWatch. Throws when there is no answer. `error` is PlateWatch's own word, if it gave one. */
export async function callPlateWatch(config: Config, method: 'POST' | 'PUT' | 'DELETE', url: string, key: string, body?: object): Promise<{ status: number; body: any; error: string | null }> {
  const r = await fetch(url, {
    method, redirect: 'error', signal: AbortSignal.timeout(config.linkTimeoutMs),
    headers: { authorization: `Bearer ${key}`, ...(body ? { 'content-type': 'application/json' } : {}) },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  const said = await r.json().catch((e: Error) => { if (e.name === 'TimeoutError') throw e; return null; });
  return { status: r.status, body: said, error: typeof said?.error === 'string' ? said.error : null };
}
export const sendAlarms = (config: Config, link: Pick<Link, 'url' | 'key_sealed'>, body: object) => callPlateWatch(config, 'POST', link.url, keyOf(config, link), body);

const license = (db: Database, c: ClientDb, on: boolean) => db.control.query('update clients set licensed_platewatch = $2 where id = $1', [c.client.id, on]);

/** What was still shared over an earlier link means nothing to a new one. */
async function forgetShared(q: pg.PoolClient): Promise<void> {
  await q.query('delete from platewatch_alerts where alarm_id in (select alarm_id from platewatch_alarms where told_at is null)');
  await q.query('delete from platewatch_alarms where told_at is null');
}

/** The AWS command's way: PlateWatch is given the hash by hand, so the link counts as made. */
export async function setLink(c: ClientDb, secretKey: Buffer, url: string, key: string): Promise<void> {
  await tx(c.pool, async (q) => {
    const { rows: [was] } = await q.query<Link>(`select ${ROW} from platewatch_link for update`);
    if (was?.state === 'unlinking') throw new Error('The last link is still being removed. Try again when unlink-platewatch says "Not linked".');
    if (!was) await forgetShared(q);
    await q.query(
      `insert into platewatch_link (url, key_sealed) values ($1, $2)
       on conflict (only_row) do update set url = excluded.url, key_sealed = excluded.key_sealed, link_id = excluded.link_id,
         state = 'linked', since = now(), problem = null, settles_at = null, held_until = '-infinity'`, [url, seal(secretKey, Buffer.from(key))]);
  });
}

export async function linkStatus(c: ClientDb): Promise<LinkStatus> {
  const { rows: [l] } = await c.pool.query(
    `select *, (select count(*)::int from platewatch_alarms where told_at is null) as open from platewatch_link`);
  if (!l) {
    const { rows: [last] } = await c.pool.query("select action from audit where action in ('platewatch_link_refused', 'platewatch_link_asked', 'platewatch_link_key', 'platewatch_unlinked') order by id desc limit 1");
    return { state: 'not_linked', linkId: null, council: null, branch: null, since: null, sharing: false, lastContactAt: null, waitingFor: null, openSharedAlarms: 0,
      problem: last?.action === 'platewatch_link_refused' ? 'platewatch_refused' : null };
  }
  const [, council = null, branch = null] = PLACE.exec(l.url) ?? [];
  const waitingFor = l.state === 'linked' ? null : l.state === 'unlinking' && (l.open || l.problem === 'alarm_open') ? 'shared_alarm' : 'platewatch';
  return {
    state: l.state, linkId: l.link_id, council, branch, since: l.since.toISOString(), sharing: l.state === 'linked' && l.enabled && c.client.licensedPlateWatch,
    lastContactAt: l.heard_at?.toISOString() ?? null, waitingFor, openSharedAlarms: l.open, problem: l.problem === 'alarm_open' ? null : l.problem,
  };
}

export async function makeLink(db: Database, config: Config, c: ClientDb, to: { council: string; branch: string }, asked: Asked): Promise<void> {
  const url = config.plateWatchUrl && `${config.plateWatchUrl}/api/duress-link/${to.council}/${to.branch}`;
  const { rows: [now] } = await c.pool.query<Link>(`select ${ROW} from platewatch_link`);
  if (now) {
    if (now.state === 'unlinking') throw new Refusal(409, 'unlinking');
    const [, council, branch] = PLACE.exec(now.url) ?? [];
    if (council !== to.council || branch !== to.branch) throw new Refusal(409, 'linked_elsewhere');
    await license(db, c, true);
    return;
  }
  if (!url || !config.plateWatchSetupKey) throw new Refusal(409, 'setup_missing');
  await license(db, c, true);
  const key = randomBytes(32).toString('base64url');
  const link = await tx(c.pool, async (q) => {
    // Held, so that the steady round leaves the first try to this request.
    const { rows: [made] } = await q.query<Link>(
      `insert into platewatch_link (url, key_sealed, state, held_by, held_until) values ($1, $2, 'linking', gen_random_uuid(), now() + make_interval(secs => $3))
       on conflict do nothing returning ${ROW}`, [url, seal(config.secretKey, Buffer.from(key)), config.linkTimeoutMs / 1000 + 5]);
    if (!made) return null;
    await forgetShared(q);
    await record(q, { actor: asked.actor, action: 'platewatch_link_asked', detail: { ...to, operatorId: asked.operatorId, reason: asked.reason } });
    return made;
  });
  // Another request was first.
  if (!link) return makeLink(db, config, c, to, asked);
  const refusal = await giveKey(db, config, c, link);
  if (refusal) throw new Refusal(409, 'platewatch_refused', { reason: refusal });
  await c.pool.query("update platewatch_link set held_until = '-infinity' where link_id = $1", [link.link_id]);
}

/** `linkId` null: whichever there is. False when there is none. */
export async function startUnlink(db: Database, c: ClientDb, linkId: string | null, asked: Asked): Promise<boolean> {
  const found = await tx(c.pool, async (q) => {
    // So that an alarm is either shared before this, or not at all.
    await lockAlarms(q);
    const { rows: [link] } = await q.query<Link>(`select ${ROW} from platewatch_link for update`);
    if (!link) return false;
    if (linkId && link.link_id !== linkId) throw new Refusal(409, 'link_changed');
    if (link.state === 'unlinking') return true;
    await q.query("update platewatch_link set state = 'unlinking', enabled = false, since = now(), problem = null, unknown = '{}'");
    await record(q, { actor: asked.actor, action: 'platewatch_unlink_asked', detail: { operatorId: asked.operatorId, reason: asked.reason } });
    return true;
  });
  if (found) await license(db, c, false);
  return found;
}

/** Gives PlateWatch the hash of a new key. Says why, if PlateWatch refused it. */
export async function giveKey(db: Database, config: Config, c: ClientDb, link: Link): Promise<string | null> {
  if (!config.plateWatchSetupKey) return null;
  // Noted before asking: this server could stop before it hears the answer.
  const { rowCount } = await c.pool.query(
    "update platewatch_link set settles_at = now() + make_interval(secs => $2) where link_id = $1 and state = 'linking'", [link.link_id, (config.linkTimeoutMs + config.linkSettleMs) / 1000]);
  if (!rowCount) return null;
  const r = await callPlateWatch(config, 'PUT', `${link.url}/key`, config.plateWatchSetupKey, { keySha256: keyHash(keyOf(config, link)) }).catch(() => null);
  const mine = "where link_id = $1 and state = 'linking'";
  if (r?.status === 200 && r.body?.linked === true) {
    await tx(c.pool, async (q) => {
      // Back to what it was: this try was answered, but an earlier one may still be on its way.
      const done = await q.query(`update platewatch_link set state = 'linked', since = now(), problem = null, settles_at = $2 ${mine}`, [link.link_id, link.settles_at]);
      if (done.rowCount) await record(q, { actor: 'CivicMAPS', action: 'platewatch_linked' });
    });
    return null;
  }
  const refusal = [[401, 'setup_key'], [404, 'not_found'], [409, 'already_linked'], [422, 'invalid']].some(([s, e]) => r?.status === s && r?.error === e) ? r!.error : null;
  if (!refusal) {
    await c.pool.query(`update platewatch_link set problem = 'platewatch_unreachable' ${mine}`, [link.link_id]);
    return null;
  }
  // An earlier request may have been taken without this server hearing of it, so the key is taken back first.
  await c.pool.query(`update platewatch_link set state = 'unlinking', since = now(), refused = true, settles_at = $2 ${mine}`, [link.link_id, link.settles_at]);
  if (!link.settles_at) await forgetKey(db, c, link);
  return refusal;
}

/** Has PlateWatch delete the hash, and then deletes the key. */
export async function takeKeyBack(db: Database, config: Config, c: ClientDb, link: Link): Promise<void> {
  const r = await callPlateWatch(config, 'DELETE', `${link.url}/key`, keyOf(config, link)).catch(() => null);
  if ((r?.status === 200 && r.body?.linked === false) || (r?.status === 401 && r.error === 'link_key')) return forgetKey(db, c, link);
  await setProblem(c, link, r?.status === 409 && r.error === 'alarm_open' ? 'alarm_open' : 'platewatch_unreachable');
}

export async function setProblem(c: ClientDb, link: Link, problem: 'alarm_open' | 'key_refused' | 'platewatch_unreachable'): Promise<void> {
  await c.pool.query('update platewatch_link set problem = $2 where link_id = $1 and problem is distinct from $2', [link.link_id, problem]);
}

export async function forgetKey(db: Database, c: ClientDb, link: Link): Promise<void> {
  await license(db, c, false);
  await tx(c.pool, async (q) => {
    const { rows: [gone] } = await q.query<{ refused: boolean }>("delete from platewatch_link where link_id = $1 and state = 'unlinking' returning refused", [link.link_id]);
    if (gone) await record(q, { actor: 'CivicMAPS', action: gone.refused ? 'platewatch_link_refused' : 'platewatch_unlinked' });
  });
}
