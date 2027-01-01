/** Where people are during an alarm. Kept only while it is active, and never written to a log. */
import type { ClientDb } from './clients.ts';
import { tx, type Queryable } from './db.ts';
import type { OfficerSession } from './officers.ts';

/** Metres, and milliseconds since the phone took it. */
export interface Position { lat: number; lon: number; accuracy: number; age: number }
export interface Route { seconds: number; metres: number; line: string }
interface Responder { id: string; number: string; position: Position | null }
export interface AlarmPositions { id: string; accountId: string; officer: Position | null; responders: Responder[] }
export interface PositionsView {
  id: string; officer: Position | null; route: Route | null;
  /** Only for the officer who raised the alarm. */
  responders?: { number: string; position: Position | null; distance: number | null; seconds: number | null }[];
}

const MAX_AGE_MS = 10 * 60_000;

/** Everything here gives up after half a second, so trouble with positions never uses up the connections that alarms need. */
const briefly = <T>(c: ClientDb, work: (q: Queryable) => Promise<T>): Promise<T> => tx(c.pool, async (q) => {
  await q.query('set local statement_timeout = 500');
  return work(q);
});

function positionFrom(sent: unknown): Position | null {
  const { lat, lon, accuracy, age } = (sent ?? {}) as Record<string, unknown>;
  const within = (v: unknown, low: number, high: number): v is number => typeof v === 'number' && v >= low && v <= high;
  return within(lat, -90, 90) && within(lon, -180, 180) && within(accuracy, 0, 1e6) && within(age, 0, MAX_AGE_MS) ? { lat, lon, accuracy, age } : null;
}

/**
 * False when the position is not usable, or this officer has no part in an active alarm. It never locks
 * the alarm, which must be able to end at any time. So it looks again after writing: if the alarm ended
 * before that look, this deletes the position, and if it ended later, `forgetAfterEnd` does.
 */
export async function savePosition(s: OfficerSession, sent: unknown): Promise<boolean> {
  const p = positionFrom(sent);
  if (!p) return false;
  const { rowCount } = await briefly(s.db, (q) => q.query(
    `with part as (
       select a.id from alarms a
        where a.ended_at is null
          and (a.account_id = $1 or exists (select 1 from acknowledgements k where k.alarm_id = a.id and k.account_id = $1)))
     insert into positions (account_id, lat, lon, accuracy, taken_at)
     select $1, $2, $3, $4, clock_timestamp() - $5 * interval '1 millisecond' where exists (select 1 from part)
     on conflict (account_id) do update set lat = excluded.lat, lon = excluded.lon, accuracy = excluded.accuracy, taken_at = excluded.taken_at`,
    [s.officer.id, p.lat, p.lon, p.accuracy, p.age]));
  // Only now, as it must see what was committed meanwhile.
  return !!rowCount && !(await briefly(s.db, (q) => forgetPositions(q, s.officer.id)));
}

/**
 * Delete the position of everyone without a part in an active alarm. A responder who signed off has
 * none. An officer in trouble keeps theirs, because losing the session does not end the alarm.
 */
async function forgetPositions(q: Queryable, only?: string): Promise<number> {
  const { rowCount } = await q.query(
    `delete from positions p
      where ($1::uuid is null or p.account_id = $1)
        and not exists (select 1 from alarms a where a.ended_at is null and a.account_id = p.account_id)
        and not exists (select 1 from alarms a join acknowledgements k on k.alarm_id = a.id
                         where a.ended_at is null and k.account_id = p.account_id
                           and exists (select 1 from sessions s where s.account_id = p.account_id and s.ended_at is null))`, [only ?? null]);
  return rowCount ?? 0;
}

/**
 * Call once the end of an alarm is committed. Trouble here must not undo that end or keep the officer
 * waiting. The sweep removes what this could not.
 */
export async function forgetAfterEnd(c: ClientDb): Promise<void> {
  await sweepPositions(c).catch(() => undefined);
}

/** A safety net, run every minute or so. */
export const sweepPositions = (c: ClientDb): Promise<number> => briefly(c, (q) => forgetPositions(q));

const POSITION = (t: string) => `case when ${t}.account_id is not null then json_build_object('lat', ${t}.lat, 'lon', ${t}.lon, 'accuracy', ${t}.accuracy,
  'age', greatest(0, round(extract(epoch from clock_timestamp() - ${t}.taken_at) * 1000))) end`;

/** Every active alarm, newest first, for all phones of a client. */
export async function readPositions(c: ClientDb): Promise<AlarmPositions[]> {
  const { rows } = await briefly(c, (q) => q.query(
    `select a.id, a.account_id, ${POSITION('p')} as officer,
            coalesce((select json_agg(json_build_object('id', o.id, 'number', o.officer_number, 'position', ${POSITION('r')}) order by k.at)
                        from acknowledgements k join accounts o on o.id = k.account_id left join positions r on r.account_id = k.account_id
                       where k.alarm_id = a.id), '[]') as responders
       from alarms a left join positions p on p.account_id = a.account_id
      where a.ended_at is null order by a.raised_at desc, a.id`));
  return rows.map((r) => ({ id: r.id, accountId: r.account_id, officer: r.officer, responders: r.responders }));
}

/** What one officer's phone is shown. */
export function positionsFor(all: AlarmPositions[], accountId: string): PositionsView[] {
  return all.map((a) => ({
    id: a.id, officer: a.officer, route: null,
    ...(a.accountId === accountId ? {
      responders: a.responders.map(({ number, position }) => ({ number, position, distance: a.officer && position && metres(a.officer, position), seconds: null })),
    } : {}),
  }));
}

/** In a straight line. */
function metres(a: Position, b: Position): number {
  const rad = (d: number) => d * Math.PI / 180;
  const h = Math.sin(rad(b.lat - a.lat) / 2) ** 2 + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(rad(b.lon - a.lon) / 2) ** 2;
  return Math.round(2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h))));
}
