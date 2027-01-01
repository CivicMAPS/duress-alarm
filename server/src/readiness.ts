import type { ClientDb } from './clients.ts';

/** The settings an alarm depends on. The app uses the same names (SetupItem.kt). */
export const SETUP_KEYS = ['overlay', 'notifications', 'fullScreen', 'location', 'exactAlarm', 'doNotDisturb', 'battery', 'installUpdates'] as const;

/** A phone reports every 2 minutes, so this allows one missed report. */
export const QUIET_MS = 5 * 60_000;

export type Status = 'not_ready' | 'not_heard' | 'ready' | 'signed_off' | 'disabled';
/** Problems first. */
const ORDER: Status[] = ['not_ready', 'not_heard', 'ready', 'signed_off', 'disabled'];

const parts = (v: string) => v.split('.').map(Number);
export function isOlder(version: string, than: string): boolean {
  const a = parts(version), b = parts(than);
  for (let i = 0; i < 3; i++) if ((a[i] ?? 0) !== (b[i] ?? 0)) return (a[i] ?? 0) < (b[i] ?? 0);
  return false;
}

export interface PhoneFacts {
  disabled: boolean; openSession: boolean; heardAt: Date | null; setup: Record<string, unknown>;
  appVersion: string | null; minAppVersion: string; now: Date;
}

export function phoneStatus(p: PhoneFacts): { status: Status; problems: string[] } {
  if (p.disabled) return { status: 'disabled', problems: [] };
  if (!p.openSession) return { status: 'signed_off', problems: [] };
  if (!p.heardAt || p.now.getTime() - p.heardAt.getTime() > QUIET_MS) return { status: 'not_heard', problems: [] };
  const problems: string[] = SETUP_KEYS.filter((k) => p.setup[k] !== true);
  if (p.appVersion && isOlder(p.appVersion, p.minAppVersion)) problems.push('appVersion');
  return { status: problems.length ? 'not_ready' : 'ready', problems };
}

export interface PhoneRow { id: string; lastName: string; number: string; status: Status; problems: string[]; heardAt: string | null; appVersion: string | null }

async function readPhones(c: ClientDb, onlyId?: string): Promise<(PhoneRow & { email: string })[]> {
  const { rows } = await c.pool.query(
    `select a.id, a.last_name, a.officer_number, a.email, a.disabled_at, s.id is not null as open, s.ended_at,
            r.setup, r.app_version, coalesce(r.heard_at, s.started_at) as heard_at, now() as now,
            (select min_app_version from settings) as min_app_version
       from accounts a
       left join lateral (select * from sessions where account_id = a.id order by started_at desc limit 1) s on true
       left join readiness r on r.session_id = s.id
      where a.role = 'officer' and ($1::uuid is null or a.id = $1)`, [onlyId ?? null]);
  return rows.map((r) => ({
    id: r.id, lastName: r.last_name, number: r.officer_number, email: r.email,
    ...phoneStatus({
      disabled: !!r.disabled_at, openSession: r.open && !r.ended_at, heardAt: r.heard_at, setup: r.setup ?? {},
      appVersion: r.app_version, minAppVersion: r.min_app_version, now: r.now,
    }),
    heardAt: r.heard_at?.toISOString() ?? null, appVersion: r.app_version,
  }));
}

const PAGE = 25;

export async function listPhones(c: ClientDb, search: string, page: number) {
  const all = await readPhones(c);
  const counts = Object.fromEntries(ORDER.map((s) => [s, all.filter((p) => p.status === s).length])) as Record<Status, number>;
  const wanted = search.trim().toUpperCase();
  const found = all
    .filter((p) => p.lastName.includes(wanted) || p.number.toUpperCase().includes(wanted))
    .sort((a, b) => ORDER.indexOf(a.status) - ORDER.indexOf(b.status) || a.lastName.localeCompare(b.lastName) || a.number.localeCompare(b.number));
  return { counts, total: found.length, rows: found.slice((page - 1) * PAGE, page * PAGE).map(({ email: _private, ...row }) => row) };
}

export async function onePhone(c: ClientDb, id: string) {
  const phone = (await readPhones(c, id))[0];
  return phone && { ...phone, disabled: phone.status === 'disabled' };
}

/** Signed-on phones that would be too old if `version` were the lowest allowed. */
export async function phonesBelow(c: ClientDb, version: string): Promise<number> {
  return (await readPhones(c)).filter((p) => !['signed_off', 'disabled'].includes(p.status) && p.appVersion && isOlder(p.appVersion, version)).length;
}

/** Returns when the server heard it, or null if the session has ended. */
export async function saveReadiness(c: ClientDb, sessionId: string, setup: Record<string, boolean>, appVersion: string): Promise<Date | null> {
  const known = Object.fromEntries(SETUP_KEYS.map((k) => [k, setup[k] === true]));
  const { rows } = await c.pool.query<{ heard_at: Date }>(
    `insert into readiness (session_id, setup, app_version) select id, $2, $3 from sessions where id = $1 and ended_at is null
     on conflict (session_id) do update set setup = excluded.setup, app_version = excluded.app_version, heard_at = now() returning heard_at`,
    [sessionId, JSON.stringify(known), appVersion]);
  return rows[0]?.heard_at ?? null;
}
