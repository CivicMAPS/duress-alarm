/**
 * The link to PlateWatch: one Code 1 in both apps (docs/superpowers/plans/2027-01-01-platewatch-link.md).
 * This server does all the talking. Every 2 seconds, and at once when an alarm changes, it sends the whole
 * state of the shared alarms and hears which Code 1s are open there. So a lost answer, a restart or hours
 * without PlateWatch lose nothing, and an alarm never waits for it.
 */
import { randomUUID } from 'node:crypto';
import type { AdminSession } from './administrators.ts';
import { closedInPlateWatch, lockAlarms, raisedInPlateWatch, shareActive } from './alarms.ts';
import { record } from './audit.ts';
import type { ClientDb } from './clients.ts';
import type { Config } from './config.ts';
import { tx, type Database } from './db.ts';
import { forgetKey, giveKey, sendAlarms, setProblem, takeKeyBack, type Link } from './linkControl.ts';
import { Refusal } from './refusal.ts';

/** Longer than one exchange may take. */
const HOLD_S = 10;
const LATE_S = 30;
/** PlateWatch takes at most 500 of each at once. */
const MOST = 200;
const OUTCOME: Record<string, { status: 'cleared' | 'cancelled'; outcome: string }> = {
  threat_resolved: { status: 'cleared', outcome: 'Threat resolved' },
  false_alarm: { status: 'cancelled', outcome: 'False alarm' },
  activated_in_error: { status: 'cancelled', outcome: 'Activated in error' },
  closed_by_administrator: { status: 'cleared', outcome: 'Closed by an administrator' },
};

interface Sent { alarms: { id: string; alerts: string[] }[]; ended: { id: string }[]; received: object[] }
interface Heard {
  linked: { alarm: string; alert: string }[];
  open: { id: string; officerNumber: string; raisedAt: number; alarm: string | null }[];
  closed: { id: string; outcome: string | null; closedBy: string | null }[];
}

async function exchange(config: Config, link: Link, sent: Sent): Promise<Heard> {
  const { status, body, error } = await sendAlarms(config, link, sent);
  if (status !== 200) throw Object.assign(new Error(`answered ${status}`), { status, keyRefused: status === 401 && error === 'link_key' });
  const heard = body as Heard | null;
  if (!heard || ![heard.linked, heard.open, heard.closed].every(Array.isArray)) throw new Error('strange answer');
  return heard;
}

/** What administrators see: null while the link is off. */
export async function linkHealth(c: ClientDb): Promise<{ late: boolean; unknown: string[] } | null> {
  if (!c.client.licensedPlateWatch) return null;
  const { rows } = await c.pool.query(
    `select coalesce(heard_at < now() - interval '${LATE_S} seconds', true) as late, unknown from platewatch_link where enabled`);
  return rows[0] ?? null;
}

export async function linkSettings(c: ClientDb): Promise<{ setUp: boolean; on: boolean }> {
  const { rows } = await c.pool.query<{ enabled: boolean }>("select enabled from platewatch_link where state = 'linked'");
  return { setUp: !!rows[0], on: !!rows[0]?.enabled && c.client.licensedPlateWatch };
}

/** Off takes effect for an alarm under way when that alarm ends. */
export async function switchLink(s: AdminSession, config: Config, on: boolean): Promise<void> {
  if (on) {
    if (!s.db.client.licensedPlateWatch) throw new Refusal(409, 'not_licensed');
    const { rows: [link] } = await s.db.pool.query<Link>("select * from platewatch_link where state = 'linked'");
    if (!link) throw new Refusal(409, 'link_not_set_up');
    await exchange(config, link, { alarms: [], ended: [], received: [] }).catch((e: { status?: number }) => {
      throw new Refusal(409, e.status === 401 || e.status === 404 ? 'link_refused' : 'link_unreachable');
    });
  }
  await tx(s.db.pool, async (c) => {
    await lockAlarms(c);
    const { rowCount } = await c.query("update platewatch_link set enabled = $1, heard_at = case when $1 then now() end, unknown = '{}' where state = 'linked'", [on]);
    // Unlinked while PlateWatch was being asked.
    if (on && !rowCount) throw new Refusal(409, 'link_not_set_up');
    if (on) await shareActive(c);
    await record(c, { actor: s.admin.name, action: 'platewatch_link', detail: { on } });
  });
}

export class PlateWatch {
  #db: Database;
  #config: Config;
  #me = randomUUID();
  #timer: NodeJS.Timeout | undefined;
  #stopped = false;
  /** Clients being dealt with. True: something changed meanwhile, so go again. */
  #busy = new Map<string, boolean>();
  #failing = new Set<string>();

  constructor(db: Database, config: Config) {
    this.#db = db;
    this.#config = config;
  }

  start(): void {
    let looking = false;
    this.#timer = setInterval(async () => {
      if (looking) return;
      looking = true;
      try {
        const { rows } = await this.#db.control.query<{ id: string }>('select id from clients');
        for (const { id } of rows) this.#go(id, false);
      } catch (e) {
        this.#config.log(`error platewatch ${(e as Error).name}`);
      } finally {
        looking = false;
      }
    }, this.#config.linkMs);
  }

  stop(): void {
    this.#stopped = true;
    clearInterval(this.#timer);
  }

  /** An alarm changed. */
  changed(clientId: string): void {
    this.#go(clientId, true);
  }

  #go(id: string, again: boolean): void {
    if (this.#stopped) return;
    if (this.#busy.has(id)) {
      if (again) this.#busy.set(id, true);
      return;
    }
    this.#busy.set(id, false);
    void (async () => {
      do {
        this.#busy.set(id, false);
        try {
          await this.#talk(await this.#db.forClient(id));
          this.#failing.delete(id);
        } catch (e) {
          // Once for each time it goes away, not every 2 seconds.
          if (!this.#failing.has(id) && !this.#stopped) this.#config.log(`error platewatch ${(e as Error).name} ${(e as { status?: number }).status ?? ''}`);
          this.#failing.add(id);
        }
      } while (this.#busy.get(id) && !this.#stopped);
      this.#busy.delete(id);
    })();
  }

  async #talk(c: ClientDb): Promise<void> {
    const { rows: [link] } = await c.pool.query<Link & { on: boolean; open: boolean; alarm_open: boolean; settled: boolean }>(
      `update platewatch_link set held_by = $1, held_until = now() + interval '${HOLD_S} seconds'
        where (held_by = $1 or held_until < now())
          and (state <> 'linked' or (enabled and $2) or exists (select 1 from platewatch_alarms where told_at is null))
        returning *, enabled and $2 as on, exists (select 1 from platewatch_alarms where told_at is null) as open,
          problem is not distinct from 'alarm_open' as alarm_open, coalesce(settles_at < now(), true) as settled`, [this.#me, c.client.licensedPlateWatch]);
    if (!link) return;
    if (link.state === 'linking') {
      await giveKey(this.#db, this.#config, c, link);
      return;
    }
    if (link.state === 'unlinking' && !link.open && !link.alarm_open) {
      if (link.settled) await takeKeyBack(this.#db, this.#config, c, link);
      return;
    }
    try {
      await this.#share(c, link);
    } catch (e) {
      const { keyRefused } = e as { keyRefused?: boolean };
      // PlateWatch no longer has the key, so nothing more can be shared or waited for.
      if (keyRefused && link.state === 'unlinking') {
        // Unless a first request could still bring it back.
        if (link.settled) await forgetKey(this.#db, c, link);
        return;
      }
      await setProblem(c, link, keyRefused ? 'key_refused' : 'platewatch_unreachable');
      throw e;
    }
    if (link.state !== 'unlinking' || !link.alarm_open) return;
    // PlateWatch said that a shared Code 1 was still open there. Ask again, now that both have talked.
    const { rowCount } = await c.pool.query(
      `update platewatch_link set held_until = now() + interval '${HOLD_S} seconds'
        where link_id = $1 and held_by = $2 and not exists (select 1 from platewatch_alarms where told_at is null)`, [link.link_id, this.#me]);
    if (rowCount) await takeKeyBack(this.#db, this.#config, c, link);
  }

  async #share(c: ClientDb, link: Link & { on: boolean }): Promise<void> {
    // Those raised while the licence was off, with the switch left on.
    if (link.on && (await c.pool.query('select 1 from alarms where ended_at is null and id not in (select alarm_id from platewatch_alarms) limit 1')).rowCount) await tx(c.pool, shareActive);
    const sent = await this.#state(c);
    const heard = await exchange(this.#config, link, sent);

    for (const l of heard.linked) await this.#belongs(c, l.alert, l.alarm);
    const unknown = new Set<string>();
    for (const o of heard.open) {
      if ((await c.pool.query('select 1 from platewatch_alerts where alert_id = $1', [o.id])).rowCount) continue;
      // Its first answer was lost.
      if (o.alarm && await this.#belongs(c, o.id, o.alarm)) continue;
      if (link.on && !(await raisedInPlateWatch(c, link.link_id, o.id, o.officerNumber, o.raisedAt))) unknown.add(o.officerNumber);
    }
    const open = heard.open.map((o) => o.id);
    // An officer can have more than one Code 1 there. The alarm ends with the last of them.
    for (const x of heard.closed) await closedInPlateWatch(c, x.id, open, `${x.outcome || 'No reason given'} (${x.closedBy || 'PlateWatch'})`.slice(0, 500));
    await c.pool.query(
      `update platewatch_alarms p set told_at = case when $2::text[] && array(select alert_id from platewatch_alerts where alarm_id = p.alarm_id) then null else now() end
        where alarm_id = any($1::uuid[])
           or (told_at is not null and alarm_id in (select alarm_id from platewatch_alerts where alert_id = any($2::text[])))`,
      [sent.ended.map((a) => a.id), open]);
    await c.pool.query("update platewatch_link set heard_at = now(), problem = case when problem = 'alarm_open' then problem end, unknown = $1 where link_id = $2", [[...unknown].sort(), link.link_id]);
  }

  /** False when the alarm is not one of ours. */
  async #belongs(c: ClientDb, alert: string, alarm: string): Promise<boolean> {
    const { rowCount } = await c.pool.query(
      `insert into platewatch_alerts (alert_id, alarm_id) select $1, alarm_id from platewatch_alarms where alarm_id::text = $2
       on conflict (alert_id) do update set alarm_id = excluded.alarm_id`, [alert, alarm]);
    return !!rowCount;
  }

  async #state(c: ClientDb): Promise<Sent> {
    const ALERTS = "coalesce((select json_agg(x.alert_id) from platewatch_alerts x where x.alarm_id = a.id), '[]') as alerts";
    // New ones first, then a different share of the rest each time, should there ever be more than fit.
    // In this order: an alarm that ends in between is sent as ended, and the next time, not at all.
    const active = await c.pool.query(
      `select a.id, o.officer_number, o.last_name, a.raised_at, ${ALERTS}, p.lat, p.lon, p.accuracy, p.taken_at,
              coalesce((select json_agg(r.officer_number order by random()) from acknowledgements k join accounts r on r.id = k.account_id where k.alarm_id = a.id), '[]') as responders
         from platewatch_alarms s join alarms a on a.id = s.alarm_id join accounts o on o.id = a.account_id left join positions p on p.account_id = a.account_id
        where s.told_at is null and a.ended_at is null
        order by exists (select 1 from platewatch_alerts x where x.alarm_id = a.id), random() limit ${MOST}`);
    const ended = await c.pool.query(
      `select a.id, o.officer_number, a.outcome, ${ALERTS},
              case when e.role = 'administrator' then coalesce(e.display_name, e.last_name) when e.id is null then 'PlateWatch' else e.last_name || ' ' || e.officer_number end as by
         from platewatch_alarms s join alarms a on a.id = s.alarm_id join accounts o on o.id = a.account_id left join accounts e on e.id = a.ended_by
        where s.told_at is null and a.ended_at is not null order by a.ended_at limit ${MOST}`);
    const over = new Set(ended.rows.map((a) => a.id));
    const alarms = active.rows.filter((a) => !over.has(a.id));
    return {
      alarms: alarms.map((a) => ({
        id: a.id, officerNumber: a.officer_number, officerName: a.last_name, raisedAt: a.raised_at.getTime(), alerts: a.alerts,
        position: a.taken_at ? { lat: a.lat, lng: a.lon, accuracyM: a.accuracy, at: a.taken_at.getTime() } : null,
      })),
      ended: ended.rows.map((a) => ({
        id: a.id, officerNumber: a.officer_number, alerts: a.alerts, by: a.by, ...(OUTCOME[a.outcome] ?? { status: 'cleared', outcome: 'Closed in PlateWatch' }),
      })),
      received: alarms.flatMap((a) => a.alerts.flatMap((alert: string) => a.responders.map((officerNumber: string) => ({ alert, officerNumber })))).slice(0, MOST),
    };
  }
}
