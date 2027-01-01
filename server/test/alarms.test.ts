import { randomUUID } from 'node:crypto';
import { beforeAll, beforeEach, expect, test } from 'vitest';
import type { AdminSession } from '../src/administrators.ts';
import { acknowledge, cancelAlarm, closeAlarm, raiseAlarm, readAlarms, viewFor } from '../src/alarms.ts';
import { createClient, type ClientDb } from '../src/clients.ts';
import type { Database } from '../src/db.ts';
import type { OfficerSession } from '../src/officers.ts';
import { addAccount, freshDatabase } from './helpers.ts';

let db: Database, alpha: ClientDb, beta: ClientDb, smith: OfficerSession, jones: OfficerSession, admin: AdminSession, n = 0;

async function officer(c: ClientDb, lastName: string, heardMinutesAgo: number | null = 0, setup: object = { doNotDisturb: true, exactAlarm: true }): Promise<OfficerSession> {
  const number = String(1000 + ++n);
  const id = await addAccount(c, { lastName, number });
  const { rows } = await c.pool.query("insert into sessions (account_id, role, token_hash) values ($1, 'officer', $2) returning id", [id, randomUUID()]);
  if (heardMinutesAgo !== null) {
    await c.pool.query("insert into readiness (session_id, setup, app_version, heard_at) values ($1, $3, '1.0.0', now() - make_interval(mins => $2))", [rows[0].id, heardMinutesAgo, JSON.stringify(setup)]);
  }
  return { db: c, sessionId: rows[0].id, officer: { id, lastName, number } };
}

beforeAll(async () => {
  ({ db } = await freshDatabase());
  alpha = await db.forClient((await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' })).id);
  beta = await db.forClient((await createClient(db, { code: 'BETA', name: 'Beta', timeZone: 'Australia/Brisbane' })).id);
});
beforeEach(async () => {
  await alpha.pool.query('truncate alarms, acknowledgements cascade');
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where ended_at is null");
  smith = await officer(alpha, 'SMITH');
  jones = await officer(alpha, 'JONES');
  admin = { db: alpha, sessionId: randomUUID(), admin: { id: await addAccount(alpha, { role: 'administrator' }), name: 'A. Morgan' } } as unknown as AdminSession;
});

const active = async (c = alpha) => (await readAlarms(c)).alarms.filter((a) => !a.endedAt);

test('a raised alarm says who and when, and each phone gets its own view', async () => {
  const id = randomUUID();
  const { alarm, revision } = await raiseAlarm(smith, id, 'button');
  expect(alarm).toEqual({
    id: expect.any(String), lastName: 'SMITH', number: smith.officer.number, raisedAt: expect.any(String), endedAt: null,
    outcome: null, endedBy: null, phoneId: id, otherPhones: 1, responding: false, responders: [],
  });
  const read = await readAlarms(alpha);
  expect(read.revision).toBe(revision);
  expect(viewFor(read.alarms[0]!, smith.officer.id)).toEqual(alarm);
  expect(viewFor(read.alarms[0]!, jones.officer.id)).toEqual({ ...alarm, phoneId: null, otherPhones: null });
});

test('one press is one alarm, however often it is sent', async () => {
  const id = randomUUID();
  const together = await Promise.all(Array.from({ length: 5 }, () => raiseAlarm(smith, id, 'volume')));
  const later = await raiseAlarm(smith, id, 'volume');
  expect(new Set([...together, later].map((r) => r.alarm.id)).size).toBe(1);
  expect(await active()).toHaveLength(1);
});

test('a second press during an alarm finds the same alarm', async () => {
  const first = await raiseAlarm(smith, randomUUID(), 'button');
  expect((await raiseAlarm(smith, randomUUID(), 'button')).alarm).toEqual(first.alarm);
});

test('a late retry does not start an ended alarm again', async () => {
  const id = randomUUID();
  await raiseAlarm(smith, id, 'button');
  await cancelAlarm(smith, id, 'false_alarm');
  expect((await raiseAlarm(smith, id, 'button')).alarm).toMatchObject({ outcome: 'false_alarm', endedAt: expect.any(String) });
  expect(await active()).toEqual([]);
  expect((await raiseAlarm(smith, randomUUID(), 'button')).alarm.endedAt).toBeNull();
});

test('a strange id never stops an alarm', async () => {
  const id = randomUUID();
  await raiseAlarm(smith, id, 'button');
  expect((await raiseAlarm(jones, id, 'button')).alarm.lastName).toBe('JONES');
  for (const odd of ['not a uuid', 'x\0y', 'z'.repeat(9_000), 7, undefined, null]) {
    const s = await officer(alpha, 'ODD');
    const first = await raiseAlarm(s, odd, 'button');
    expect((await raiseAlarm(s, odd, 'button')).alarm.id).toBe(first.alarm.id);
    if (odd) expect((await cancelAlarm(s, odd, 'false_alarm')).alarm.id).toBe(first.alarm.id);
  }
  const s = await officer(alpha, 'ODD');
  await cancelAlarm(s, 'not a uuid', 'false_alarm');
  expect((await raiseAlarm(s, 'not a uuid', 'button')).alarm.endedAt).not.toBeNull();
});

test('two officers in the same second are two alarms, newest first', async () => {
  await Promise.all([raiseAlarm(smith, randomUUID(), 'button'), raiseAlarm(jones, randomUUID(), 'button')]);
  const both = await active();
  expect(both.map((a) => a.lastName).sort()).toEqual(['JONES', 'SMITH']);
  expect(both[0]!.raisedAt >= both[1]!.raisedAt).toBe(true);
});

test('counts only other phones heard from in the last 5 minutes whose siren can sound', async () => {
  await officer(alpha, 'QUIET', 6);
  await officer(alpha, 'NEVER', null);
  await officer(alpha, 'DND', 0, { doNotDisturb: false, exactAlarm: true });
  await officer(alpha, 'TIMER', 0, { doNotDisturb: true, exactAlarm: false });
  const gone = await officer(alpha, 'GONE');
  await alpha.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where id = $1", [gone.sessionId]);
  expect((await raiseAlarm(smith, randomUUID(), 'button')).alarm.otherPhones).toBe(1);
});

test('a colleague with an alarm of their own is silent, so both are told that nobody can hear them', async () => {
  const phoneId = randomUUID();
  expect((await raiseAlarm(smith, randomUUID(), 'button')).alarm.otherPhones).toBe(1);
  expect((await raiseAlarm(jones, phoneId, 'button')).alarm.otherPhones).toBe(0);
  const seen = async () => viewFor((await readAlarms(alpha)).alarms.find((a) => a.lastName === 'SMITH')!, smith.officer.id).otherPhones;
  expect(await seen()).toBe(0);
  await cancelAlarm(jones, phoneId, 'false_alarm');
  expect(await seen()).toBe(1);
});

test('acknowledging', async () => {
  const { alarm } = await raiseAlarm(smith, randomUUID(), 'button');
  const first = await acknowledge(jones, alarm.id);
  expect(first.alarm).toMatchObject({ responding: true, responders: [{ lastName: 'JONES', number: jones.officer.number, at: expect.any(String) }] });
  expect((await acknowledge(jones, alarm.id)).alarm).toEqual(first.alarm);
  await expect(acknowledge(smith, alarm.id)).rejects.toMatchObject({ status: 409, body: { error: 'own_alarm' } });
  await cancelAlarm(smith, alarm.phoneId!, 'threat_resolved');
  const late = await acknowledge(await officer(alpha, 'LATE'), alarm.id);
  expect(late.alarm).toMatchObject({ outcome: 'threat_resolved', endedBy: 'SMITH', responding: false });
  expect(late.alarm.responders).toHaveLength(1);
  for (const id of [randomUUID(), 'nonsense']) await expect(acknowledge(jones, id)).rejects.toMatchObject({ status: 404 });
  await expect(acknowledge(await officer(beta, 'OTHER'), alarm.id)).rejects.toMatchObject({ status: 404 });
});

test('cancelling: only your own, and the first reason stays', async () => {
  const id = randomUUID();
  await raiseAlarm(smith, id, 'button');
  await cancelAlarm(jones, id, 'false_alarm');
  expect(await active()).toHaveLength(1);
  const first = await cancelAlarm(smith, id, 'activated_in_error');
  expect((await cancelAlarm(smith, id, 'threat_resolved')).alarm).toEqual(first.alarm);
  expect(first.alarm).toMatchObject({ outcome: 'activated_in_error', endedBy: 'SMITH' });
});

test('cancelled before it was ever received: a late raise alerts nobody', async () => {
  const id = randomUUID();
  expect((await cancelAlarm(smith, id, 'activated_in_error')).alarm.endedAt).not.toBeNull();
  await raiseAlarm(smith, id, 'button');
  expect(await active()).toEqual([]);
});

test('cancelling a press that had joined an earlier alarm ends that alarm', async () => {
  await raiseAlarm(smith, randomUUID(), 'button');
  const second = randomUUID();
  await cancelAlarm(smith, second, 'threat_resolved');
  await raiseAlarm(smith, second, 'button');
  expect(await active()).toEqual([]);
});

test('an administrator closes an alarm with a reason, once', async () => {
  const { alarm } = await raiseAlarm(smith, randomUUID(), 'button');
  for (const note of ['    abcd    ', 'x'.repeat(501)]) await expect(closeAlarm(admin, alarm.id, note)).rejects.toMatchObject({ status: 400 });
  await closeAlarm(admin, alarm.id, ' Officer is safe at the depot ');
  expect((await readAlarms(alpha)).alarms[0]).toMatchObject({ outcome: 'closed_by_administrator', endedBy: 'administrator' });
  expect((await alpha.pool.query('select note from alarms')).rows).toEqual([{ note: 'Officer is safe at the depot' }]);
  expect((await alpha.pool.query('select actor, action from audit where subject = $1', [alarm.id])).rows).toEqual([{ actor: 'A. Morgan', action: 'alarm_closed' }]);
  await expect(closeAlarm(admin, alarm.id, 'Closing again')).rejects.toMatchObject({ status: 409, body: { error: 'already_ended' } });
  await expect(closeAlarm(admin, randomUUID(), 'Closing nothing')).rejects.toMatchObject({ status: 404 });
});

test('everything works while the client is under review', async () => {
  await db.control.query("update clients set status = 'review' where id = $1", [alpha.client.id]);
  const c = await db.forClient(alpha.client.id);
  const mine = { ...smith, db: c }, id = randomUUID();
  const { alarm } = await raiseAlarm(mine, id, 'button');
  await acknowledge({ ...jones, db: c }, alarm.id);
  await cancelAlarm(mine, id, 'false_alarm');
  await closeAlarm({ ...admin, db: c }, (await raiseAlarm(mine, randomUUID(), 'button')).alarm.id, 'Checked by radio');
  await db.control.query("update clients set status = 'active' where id = $1", [alpha.client.id]);
});

test('the list keeps an ended alarm for an hour, and the number rises with every change', async () => {
  const before = (await readAlarms(alpha)).revision;
  const id = randomUUID();
  const raised = await raiseAlarm(smith, id, 'button');
  const ended = await cancelAlarm(smith, id, 'false_alarm');
  expect(raised.revision).toBeGreaterThan(before);
  expect(ended.revision).toBeGreaterThan(raised.revision);
  expect((await readAlarms(alpha)).alarms).toHaveLength(1);
  await alpha.pool.query("update alarms set raised_at = now() - interval '2 hours', ended_at = now() - interval '61 minutes'");
  expect((await readAlarms(alpha)).alarms).toEqual([]);
});
