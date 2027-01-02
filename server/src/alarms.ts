/** The rules for alarms. The server decides; phones repeat a request until it is answered. */
import { createHash, randomUUID } from 'node:crypto';
import type pg from 'pg';
import type { AdminSession } from './administrators.ts';
import { record } from './audit.ts';
import type { ClientDb } from './clients.ts';
import { tx, type Queryable } from './db.ts';
import { notify } from './live.ts';
import type { OfficerSession } from './officers.ts';
import { forgetAfterEnd } from './positions.ts';
import { QUIET_MS } from './readiness.ts';
import { Refusal } from './refusal.ts';

export const OUTCOMES = ['threat_resolved', 'false_alarm', 'activated_in_error'] as const;
export type Outcome = (typeof OUTCOMES)[number];

interface Responder { id: string; lastName: string; number: string; at: string }
export interface AlarmRow {
  id: string; accountId: string; phoneId: string; lastName: string; number: string; raisedAt: string;
  endedAt: string | null; outcome: Outcome | 'closed_by_administrator' | 'closed_in_platewatch' | null; endedBy: string | null; responders: Responder[];
  /** Other phones that can sound this alarm now. Null once it has ended. */
  otherPhones: number | null;
}
export interface AlarmView extends Omit<AlarmRow, 'accountId' | 'phoneId' | 'responders'> {
  phoneId: string | null; responding: boolean; responders: Omit<Responder, 'id'>[];
}
interface Answer { revision: number; alarm: AlarmView }

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

/** The id a phone gave its alarm. A strange one must never stop an alarm, so it is turned into a UUID, always the same one. */
function phoneIdFrom(sent: unknown): string {
  if (sent === undefined || sent === null) return randomUUID();
  const text = String(sent);
  return UUID.test(text) ? text.toLowerCase() : createHash('sha256').update(text).digest('hex').slice(0, 32).replace(/(.{8})(.{4})(.{4})(.{4})/, '$1-$2-$3-$4-');
}

// A phone is silent during its own officer's alarm. The two settings are the ones its siren cannot do without.
const SELECT = `
  select a.id, a.account_id, a.phone_id, o.last_name, o.officer_number, a.raised_at, a.ended_at, a.outcome,
         case when a.outcome in ('closed_by_administrator', 'closed_in_platewatch') then 'administrator' when a.ended_at is not null then o.last_name end as ended_by,
         coalesce((select json_agg(json_build_object('id', r.id, 'lastName', r.last_name, 'number', r.officer_number, 'at', k.at) order by k.at)
                     from acknowledgements k join accounts r on r.id = k.account_id where k.alarm_id = a.id), '[]') as responders,
         case when a.ended_at is null then (
           select count(*)::int from sessions s join readiness p on p.session_id = s.id
            where s.role = 'officer' and s.ended_at is null and p.heard_at > now() - interval '${QUIET_MS} milliseconds'
              and p.setup @> '{"doNotDisturb": true, "exactAlarm": true}'
              and not exists (select 1 from alarms own where own.account_id = s.account_id and own.ended_at is null)) end as other_phones
    from alarms a join accounts o on o.id = a.account_id`;

const rowFrom = (r: Record<string, any>): AlarmRow => ({
  id: r.id, accountId: r.account_id, phoneId: r.phone_id, lastName: r.last_name, number: r.officer_number,
  raisedAt: r.raised_at.toISOString(), endedAt: r.ended_at?.toISOString() ?? null, outcome: r.outcome, endedBy: r.ended_by, otherPhones: r.other_phones,
  responders: r.responders.map((x: Responder) => ({ ...x, at: new Date(x.at).toISOString() })),
});

const one = async (q: Queryable, where: string, values: unknown[]) => {
  const { rows } = await q.query(`${SELECT} where ${where}`, values);
  return rows[0] && rowFrom(rows[0]);
};
const byPhoneId = (q: Queryable, accountId: string, phoneId: string) => one(q, 'a.account_id = $1 and a.phone_id = $2', [accountId, phoneId]);
const activeOf = (q: Queryable, accountId: string) => one(q, 'a.account_id = $1 and a.ended_at is null', [accountId]);

/** What one officer's phone is shown. */
export function viewFor({ accountId: owner, phoneId, otherPhones, responders, ...row }: AlarmRow, accountId: string): AlarmView {
  return {
    ...row,
    // The word that phones know. Both mean someone at a desk closed it.
    outcome: row.outcome === 'closed_in_platewatch' ? 'closed_by_administrator' : row.outcome,
    phoneId: owner === accountId ? phoneId : null, otherPhones: owner === accountId ? otherPhones : null, responding: responders.some((r) => r.id === accountId),
    responders: responders.map(({ id: _private, ...r }) => r),
  };
}

/** One change at a time for each client. `work` says which alarm it changed, if any. */
async function change<T extends { changed: boolean }>(db: ClientDb, work: (c: pg.PoolClient) => Promise<T>): Promise<T & { revision: number }> {
  return tx(db.pool, async (c) => {
    await lockAlarms(c);
    const done = await work(c);
    const { rows } = await c.query(done.changed
      ? 'update alarm_state set revision = revision + 1 returning revision' : 'select revision from alarm_state');
    if (done.changed) await notify(c, { kind: 'alarms', clientId: db.client.id });
    return { ...done, revision: Number(rows[0].revision) };
  });
}

/** Holds alarms still until the transaction ends. Taken before the link's row, never after it. */
export async function lockAlarms(c: pg.PoolClient): Promise<void> {
  await c.query('select 1 from alarm_state for update');
}

/** Holds alarms still until the transaction ends, so none can be raised just after this looked. */
export async function hasActiveAlarm(c: pg.PoolClient, accountId: string): Promise<boolean> {
  await lockAlarms(c);
  return !!(await activeOf(c, accountId));
}

/** Noted with the alarm itself, so PlateWatch hears of it however soon it ends or this server restarts. */
async function share(c: pg.PoolClient, db: ClientDb, alarmId: string): Promise<void> {
  if (db.client.licensedPlateWatch) await c.query('insert into platewatch_alarms (alarm_id) select $1 from platewatch_link where enabled', [alarmId]);
}

/** Shares every active alarm if the link is on. Holds alarms still, so each is shared either here or as it is raised. */
export async function shareActive(c: pg.PoolClient): Promise<void> {
  await lockAlarms(c);
  await c.query(`insert into platewatch_alarms (alarm_id) select id from alarms
    where ended_at is null and exists (select 1 from platewatch_link where enabled) on conflict do nothing`);
}

export async function raiseAlarm(s: OfficerSession, sentId: unknown, by: 'button' | 'volume'): Promise<Answer> {
  const me = s.officer.id, phoneId = phoneIdFrom(sentId);
  const { revision, row } = await change(s.db, async (c) => {
    let row = await byPhoneId(c, me, phoneId) ?? await activeOf(c, me);
    const changed = !row;
    if (!row) {
      await c.query('insert into alarms (account_id, phone_id, raised_by) values ($1, $2, $3)', [me, phoneId, by]);
      row = (await byPhoneId(c, me, phoneId))!;
      await share(c, s.db, row.id);
    }
    return { changed, row };
  });
  return { revision, alarm: viewFor(row, me) };
}

export async function acknowledge(s: OfficerSession, alarmId: string): Promise<Answer> {
  const me = s.officer.id;
  const { revision, row } = await change(s.db, async (c) => {
    const row = UUID.test(alarmId) ? await one(c, 'a.id = $1', [alarmId]) : undefined;
    if (!row) throw new Refusal(404, 'not_found');
    if (row.accountId === me) throw new Refusal(409, 'own_alarm');
    if (row.endedAt) return { changed: false, row };
    const added = await c.query('insert into acknowledgements (alarm_id, account_id) values ($1, $2) on conflict do nothing', [alarmId, me]);
    return added.rowCount ? { changed: true, row: (await one(c, 'a.id = $1', [alarmId]))! } : { changed: false, row };
  });
  return { revision, alarm: viewFor(row, me) };
}

export async function cancelAlarm(s: OfficerSession, sentId: unknown, outcome: Outcome): Promise<Answer> {
  const me = s.officer.id, phoneId = phoneIdFrom(sentId);
  const { revision, row } = await change(s.db, async (c) => {
    const known = await byPhoneId(c, me, phoneId);
    if (known?.endedAt) return { changed: false, row: known };
    // A press the server has not seen yet may still arrive. Recorded as ended, it will alert nobody.
    const active = known ?? await activeOf(c, me);
    if (!known) {
      const { rows } = await c.query<{ id: string }>(
        `insert into alarms (account_id, phone_id, raised_by, raised_at, ended_at, outcome, ended_by)
         values ($1, $2, 'button', now(), now(), $3, $1) returning id`, [me, phoneId, outcome]);
      await share(c, s.db, rows[0]!.id);
    }
    if (active) await c.query('update alarms set ended_at = clock_timestamp(), outcome = $2, ended_by = $3 where id = $1', [active.id, outcome, me]);
    return { changed: true, row: (active ? await one(c, 'a.id = $1', [active.id]) : await byPhoneId(c, me, phoneId))! };
  });
  await forgetAfterEnd(s.db);
  return { revision, alarm: viewFor(row, me) };
}

export async function closeAlarm(s: AdminSession, alarmId: string, sentNote: string): Promise<void> {
  const note = sentNote.trim();
  if (note.length < 5 || note.length > 500) throw new Refusal(400, 'bad_request');
  await change(s.db, async (c) => {
    const row = UUID.test(alarmId) ? await one(c, 'a.id = $1', [alarmId]) : undefined;
    if (!row) throw new Refusal(404, 'not_found');
    if (row.endedAt) throw new Refusal(409, 'already_ended');
    await c.query("update alarms set ended_at = clock_timestamp(), outcome = 'closed_by_administrator', ended_by = $2, note = $3 where id = $1", [alarmId, s.admin.id, note]);
    await record(c, { actor: s.admin.name, action: 'alarm_closed', subject: alarmId });
    return { changed: true };
  });
  await forgetAfterEnd(s.db);
}

/**
 * A Code 1 raised in PlateWatch: joins that officer's active alarm or raises one. One from before an ending that
 * PlateWatch has not heard of yet belongs to that ended alarm, and the next exchange closes it there. False when
 * no officer here has that number.
 */
export async function raisedInPlateWatch(db: ClientDb, linkId: string, alertId: string, number: string, raisedAt: number): Promise<boolean> {
  const { known } = await change(db, async (c) => {
    // Switched off or unlinked while PlateWatch was answering.
    if (!(await c.query('select 1 from platewatch_link where link_id = $1 and enabled', [linkId])).rowCount) return { changed: false, known: true };
    const { rows: [officer] } = await c.query<{ id: string }>("select id from accounts where role = 'officer' and officer_number = $1", [number]);
    if (!officer) return { changed: false, known: false };
    if ((await c.query('select 1 from platewatch_alerts where alert_id = $1', [alertId])).rowCount) return { changed: false, known: true };
    const active = await activeOf(c, officer.id) ?? (await c.query<{ id: string }>(
      `select a.id from alarms a join platewatch_alarms s on s.alarm_id = a.id
        where a.account_id = $1 and s.told_at is null and a.ended_at >= $2 order by a.ended_at limit 1`, [officer.id, new Date(raisedAt)])).rows[0];
    const id = active?.id ?? (await c.query<{ id: string }>(
      `insert into alarms (account_id, phone_id, raised_by, raised_at)
       values ($1, gen_random_uuid(), 'platewatch', least($2, clock_timestamp())) returning id`, [officer.id, new Date(raisedAt)])).rows[0]!.id;
    await c.query('insert into platewatch_alarms (alarm_id) values ($1) on conflict do nothing', [id]);
    await c.query('insert into platewatch_alerts (alert_id, alarm_id) values ($1, $2)', [alertId, id]);
    return { changed: !active, known: true };
  });
  return known;
}

/** A Code 1 closed in PlateWatch ends its alarm here, unless another of that alarm's is in `open`. */
export async function closedInPlateWatch(db: ClientDb, alertId: string, open: string[], note: string): Promise<void> {
  const active = `select a.id from alarms a join platewatch_alerts x on x.alarm_id = a.id where x.alert_id = $1 and a.ended_at is null
    and not exists (select 1 from platewatch_alerts y where y.alarm_id = a.id and y.alert_id = any($2::text[]))`;
  if (!(await db.pool.query(active, [alertId, open])).rowCount) return;
  const { changed } = await change(db, async (c) => {
    const { rowCount } = await c.query(`update alarms set ended_at = clock_timestamp(), outcome = 'closed_in_platewatch', note = $3 where id in (${active})`, [alertId, open, note]);
    return { changed: !!rowCount };
  });
  if (changed) await forgetAfterEnd(db);
}

/** Every active alarm and those that ended in the last hour, newest first. */
export async function readAlarms(c: ClientDb): Promise<{ revision: number; alarms: AlarmRow[] }> {
  // One statement, so the number always belongs to the list.
  const { rows } = await c.pool.query(
    `select s.revision, x.* from alarm_state s
       left join (${SELECT} where a.ended_at is null or a.ended_at > now() - interval '1 hour') x on true
      order by x.raised_at desc, x.id`);
  return { revision: Number(rows[0].revision), alarms: rows.filter((r) => r.id).map(rowFrom) };
}
