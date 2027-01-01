import { randomUUID } from 'node:crypto';
import { beforeAll, beforeEach, expect, test } from 'vitest';
import type { AdminSession } from '../src/administrators.ts';
import { acknowledge, cancelAlarm, closeAlarm, raiseAlarm } from '../src/alarms.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import type { Database } from '../src/db.ts';
import type { OfficerSession } from '../src/officers.ts';
import { claimRoutes, positionsFor, readPositions, savePosition, saveRoute, sweepPositions } from '../src/positions.ts';
import { addAccount, freshDatabase } from './helpers.ts';

// Every point is in the open ocean near 0, 0.
const at = (lat = 0.001, lon = 0.001) => ({ lat, lon, accuracy: 8, age: 0 });
let db: Database, alpha: ClientDb, beta: ClientDb, smith: OfficerSession, jones: OfficerSession, lee: OfficerSession, admin: AdminSession, n = 0;

async function officer(c: ClientDb, lastName: string): Promise<OfficerSession> {
  const number = String(1000 + ++n);
  const id = await addAccount(c, { lastName, number });
  const { rows } = await c.pool.query("insert into sessions (account_id, role, token_hash) values ($1, 'officer', $2) returning id", [id, randomUUID()]);
  return { db: c, sessionId: rows[0].id, officer: { id, lastName, number } };
}
const raise = async (s: OfficerSession) => (await raiseAlarm(s, randomUUID(), 'button')).alarm.id;
const stored = async (c = alpha) => (await c.pool.query('select account_id from positions')).rows.map((r) => r.account_id);
const shownTo = async (s: OfficerSession) => positionsFor(await readPositions(s.db), s.officer.id);

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  beta = await db.forClient((await createClient(db, { code: 'BETA', name: 'Beta', timeZone: 'Australia/Brisbane' })).id);
});
beforeEach(async () => {
  await alpha.pool.query('truncate alarms, acknowledgements, positions, routes cascade');
  [smith, jones, lee] = [await officer(alpha, 'SMITH'), await officer(alpha, 'JONES'), await officer(alpha, 'LEE')];
  admin = { db: alpha, sessionId: randomUUID(), admin: { id: await addAccount(alpha, { role: 'administrator' }), name: 'A. Morgan' } } as unknown as AdminSession;
});

test('nothing is stored without a part in an active alarm', async () => {
  expect(await savePosition(smith, at())).toBe(false);
  const id = await raise(smith);
  expect(await savePosition(jones, at())).toBe(false);
  await acknowledge(jones, id);
  await cancelAlarm(smith, null, 'false_alarm');
  expect(await savePosition(smith, at())).toBe(false);
  expect(await savePosition(jones, at())).toBe(false);
  expect(await stored()).toEqual([]);
});

test('only the latest position of each person is kept', async () => {
  const id = await raise(smith);
  await acknowledge(jones, id);
  for (let i = 1; i <= 20; i++) expect(await savePosition(smith, at(i / 1000))).toBe(true);
  await savePosition(jones, at(0.5));
  expect((await stored()).sort()).toEqual([smith.officer.id, jones.officer.id].sort());
  expect((await shownTo(jones))[0]!.officer).toMatchObject({ lat: 0.02, lon: 0.001, accuracy: 8 });
});

test('ending an alarm deletes its positions, whoever ends it', async () => {
  for (const end of [(_: string) => cancelAlarm(smith, null, 'threat_resolved'), (id: string) => closeAlarm(admin, id, 'Phone was lost')]) {
    const id = await raise(smith);
    await acknowledge(jones, id);
    await savePosition(smith, at());
    await savePosition(jones, at());
    expect(await stored()).toHaveLength(2);
    await end(id);
    expect(await stored()).toEqual([]);
  }
});

test('a responder to two alarms keeps sharing until both have ended', async () => {
  const first = await raise(smith), second = await raise(lee);
  await acknowledge(jones, first);
  await acknowledge(jones, second);
  for (const s of [smith, jones, lee]) await savePosition(s, at());
  await cancelAlarm(smith, null, 'threat_resolved');
  expect((await stored()).sort()).toEqual([jones.officer.id, lee.officer.id].sort());
  await cancelAlarm(lee, null, 'threat_resolved');
  expect(await stored()).toEqual([]);
});

test('a position on its way when the alarm ends is never left behind', async () => {
  for (let i = 0; i < 50; i++) {
    const id = await raise(smith);
    await acknowledge(jones, id);
    await Promise.all([savePosition(smith, at()), savePosition(jones, at()), cancelAlarm(smith, null, 'threat_resolved'), savePosition(smith, at()), savePosition(jones, at())]);
    expect(await stored()).toEqual([]);
  }
});

test('only the officer in trouble sees responders, and nobody sees another client', async () => {
  const id = await raise(smith);
  await acknowledge(jones, id);
  await savePosition(smith, { ...at(0, 0), age: 4_000 });
  await savePosition(jones, at(0.01, 0));
  const mine = (await shownTo(smith))[0]!;
  expect(mine).toMatchObject({ id, route: null, officer: { lat: 0, lon: 0 }, responders: [{ number: jones.officer.number, position: { lat: 0.01, lon: 0 }, route: null }] });
  // A hundredth of a degree of latitude.
  expect(mine.responders![0]!.distance).toBeCloseTo(1112, -1);
  expect(mine.officer!.age).toBeGreaterThanOrEqual(4_000);
  expect(mine.officer!.age).toBeLessThan(6_000);
  for (const s of [jones, lee]) {
    const seen = (await shownTo(s))[0]!;
    expect(seen.officer).toMatchObject({ lat: 0, lon: 0 });
    expect(seen).not.toHaveProperty('responders');
    expect(JSON.stringify(seen)).not.toContain('0.01');
  }
  expect(await shownTo(await officer(beta, 'STRANGER'))).toEqual([]);
});

test('an alarm is listed before anyone has a position', async () => {
  const id = await raise(smith);
  await acknowledge(jones, id);
  expect(await shownTo(smith)).toEqual([{ id, officer: null, route: null, responders: [{ number: jones.officer.number, position: null, distance: null, route: null }] }]);
});

test('an impossible position is refused', async () => {
  await raise(smith);
  const wrong = [{ lat: 90.1 }, { lon: -180.1 }, { lat: '1' }, { lon: null }, { accuracy: -1 }, { accuracy: NaN }, { age: -1 }, { age: 600_001 }, { age: undefined }];
  for (const w of wrong) expect(await savePosition(smith, { ...at(), ...w }), JSON.stringify(w)).toBe(false);
  for (const w of [null, undefined, 'text', []]) expect(await savePosition(smith, w)).toBe(false);
  expect(await stored()).toEqual([]);
});

test('the sweep removes what was missed, and a responder who signed off', async () => {
  const id = await raise(smith);
  await acknowledge(jones, id);
  for (const s of [smith, jones]) await savePosition(s, at());
  await alpha.pool.query('insert into positions (account_id, lat, lon, accuracy, taken_at) values ($1, 0, 0, 1, now())', [lee.officer.id]);
  // The officer in trouble stays on the map even if their session has ended.
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where account_id = any($1)", [[smith.officer.id, jones.officer.id]]);
  expect(await sweepPositions(alpha)).toBe(2);
  expect(await stored()).toEqual([smith.officer.id]);
});

const WAY = { seconds: 360, metres: 1_900, line: '??_ibE_ibE', walk: false };
const older = (seconds: number) => alpha.pool.query("update routes set asked_at = asked_at - $1 * interval '1 second', found_at = found_at - $1 * interval '1 second'", [seconds]);
/** An alarm with one responder, both with a position. */
async function onTheWay(): Promise<string> {
  const id = await raise(smith);
  await acknowledge(jones, id);
  await savePosition(smith, at(0));
  await savePosition(jones, at(0.02));
  return id;
}

test('a route is due once both positions are known, and then every 30 seconds, for one server copy only', async () => {
  const id = await raise(smith);
  await acknowledge(jones, id);
  await savePosition(jones, at(0.02));
  expect(await claimRoutes(alpha)).toEqual([]);
  await savePosition(smith, at(0));
  const claims = (await Promise.all([1, 2, 3, 4].map(() => claimRoutes(alpha)))).flat();
  expect(claims).toEqual([{ alarmId: id, accountId: jones.officer.id, from: { lat: 0.02, lon: 0.001 }, to: { lat: 0, lon: 0.001 }, metres: 2_224 }]);
  await older(29);
  expect(await claimRoutes(alpha)).toEqual([]);
  await older(2);
  expect(await claimRoutes(alpha)).toHaveLength(1);
});

test('no route is asked for from where the responder used to be', async () => {
  await onTheWay();
  await alpha.pool.query("update positions set taken_at = now() - interval '31 seconds' where account_id = $1", [jones.officer.id]);
  expect(await claimRoutes(alpha)).toEqual([]);
  await savePosition(jones, at(0.02));
  await alpha.pool.query("update positions set taken_at = now() - interval '5 minutes' where account_id = $1", [smith.officer.id]);
  expect(await claimRoutes(alpha), 'the way to the last position is still wanted').toHaveLength(1);
});

test('the responder gets their own route, the officer its time and length, and nobody else anything', async () => {
  const id = await onTheWay();
  const [due] = await claimRoutes(alpha);
  expect(await saveRoute(alpha, due!, WAY)).toBe(true);
  expect((await shownTo(jones))[0]!.route).toEqual({ ...WAY, age: expect.any(Number) });
  const mine = (await shownTo(smith))[0]!;
  expect(mine.route).toBeNull();
  expect(mine.responders![0]!.route).toEqual({ seconds: 360, metres: 1_900, walk: false });
  expect((await shownTo(lee))[0]).toMatchObject({ id, route: null });
  // A few failures in a row leave the last route, but not for long.
  await older(89);
  expect((await shownTo(jones))[0]!.route!.age).toBeGreaterThanOrEqual(89_000);
  await older(2);
  expect((await shownTo(jones))[0]!.route).toBeNull();
  expect((await shownTo(smith))[0]!.responders![0]).toMatchObject({ distance: 2_224, route: null });
});

test('ending the alarm deletes its routes, asks for no more, and drops an answer that comes later', async () => {
  await onTheWay();
  const [due] = await claimRoutes(alpha);
  await saveRoute(alpha, due!, WAY);
  await cancelAlarm(smith, null, 'threat_resolved');
  const left = async () => (await alpha.pool.query('select * from routes')).rows;
  expect(await left()).toEqual([]);
  expect(await claimRoutes(alpha)).toEqual([]);
  expect(await saveRoute(alpha, due!, WAY)).toBe(false);
  expect(await left()).toEqual([]);
});

test('a route is refused after the end, even when its row was claimed a moment too late', async () => {
  const id = await onTheWay();
  const [due] = await claimRoutes(alpha);
  await cancelAlarm(smith, null, 'threat_resolved');
  await alpha.pool.query('insert into routes (alarm_id, account_id, asked_at) values ($1, $2, now())', [id, jones.officer.id]);
  expect(await saveRoute(alpha, due!, WAY)).toBe(false);
  expect((await alpha.pool.query('select line from routes')).rows).toEqual([{ line: null }]);
});

test('trouble with routes does not keep positions after the end', async () => {
  for (const trouble of ['lock table routes in access exclusive mode', 'alter table routes rename to hidden']) {
    await onTheWay();
    const c = await alpha.pool.connect();
    const missing = trouble.startsWith('alter');
    try {
      await c.query('begin');
      await c.query(trouble);
      if (missing) await c.query('commit');
      await cancelAlarm(smith, null, 'threat_resolved');
      expect((await alpha.pool.query('select * from positions')).rows).toEqual([]);
    } finally {
      await c.query(missing ? 'alter table hidden rename to routes' : 'rollback');
      c.release();
    }
  }
});

test('an answer on its way when the alarm ends is never left behind', async () => {
  for (let i = 0; i < 30; i++) {
    await onTheWay();
    const [due] = await claimRoutes(alpha);
    await Promise.all([saveRoute(alpha, due!, WAY), cancelAlarm(smith, null, 'threat_resolved'), saveRoute(alpha, due!, WAY)]);
    expect((await alpha.pool.query('select * from routes')).rows).toEqual([]);
  }
});

test('a responder who signed off has no route', async () => {
  await onTheWay();
  const [due] = await claimRoutes(alpha);
  await saveRoute(alpha, due!, WAY);
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where account_id = $1", [jones.officer.id]);
  await sweepPositions(alpha);
  expect((await alpha.pool.query('select * from routes')).rows).toEqual([]);
});

test('positions and routes are in two unlogged tables, which the database empties after a crash or a restore', async () => {
  const { rows } = await alpha.pool.query(
    `select c.relname, c.relpersistence, a.attname from pg_attribute a join pg_class c on c.oid = a.attrelid
      where c.relnamespace = current_schema()::regnamespace and c.relkind = 'r' and a.attnum > 0
        and (a.attname ~* '^(lat|lon|lng|latitude|longitude|position|location|accuracy|line)$' or a.atttypid in ('point'::regtype, 'float8'::regtype))`);
  expect(rows.map((r) => r.attname).sort()).toEqual(['accuracy', 'lat', 'line', 'lon']);
  expect(new Set(rows.map((r) => `${r.relname} ${r.relpersistence}`))).toEqual(new Set(['positions u', 'routes u']));
});
