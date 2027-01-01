import type { FastifyInstance } from 'fastify';
import type { AdminSession } from '../administrators.ts';
import { closeAlarm } from '../alarms.ts';
import type { ClientDb } from '../clients.ts';
import { linkHealth } from '../platewatch.ts';
import { onePhone } from '../readiness.ts';
import { body, text } from './schema.ts';

const SELECT = `
  select a.id, a.account_id, o.last_name, o.officer_number, a.raised_at, a.raised_by, a.ended_at, a.outcome, a.note,
         case when a.outcome = 'closed_in_platewatch' then 'PlateWatch' when e.role = 'administrator' then coalesce(e.display_name, e.last_name) else e.last_name || ' ' || e.officer_number end as ended_by`;
const FROM = 'from alarms a join accounts o on o.id = a.account_id left join accounts e on e.id = a.ended_by';

const common = (r: Record<string, any>) => ({
  id: r.id, lastName: r.last_name, number: r.officer_number, raisedAt: r.raised_at.toISOString(),
  endedAt: r.ended_at?.toISOString() ?? null, outcome: r.outcome, endedBy: r.ended_by,
});

/** Active alarms, and those that ended in the last hour so that an open page can say how. */
async function current(c: ClientDb) {
  const { rows } = await c.pool.query(
    `${SELECT}, (select coalesce(json_agg(json_build_object('lastName', r.last_name, 'number', r.officer_number, 'at', k.at) order by k.at), '[]')
                   from acknowledgements k join accounts r on r.id = k.account_id where k.alarm_id = a.id) as responders
       ${FROM} where a.ended_at is null or a.ended_at > now() - interval '1 hour' order by a.raised_at desc, a.id`);
  return Promise.all(rows.map(async (r) => {
    const phone = r.ended_at ? undefined : await onePhone(c, r.account_id);
    return { ...common(r), raisedBy: r.raised_by, responders: r.responders, phone: phone ? { status: phone.status, heardAt: phone.heardAt } : null };
  }));
}

const PAGE = 25;
async function records(c: ClientDb, page: number) {
  const { rows } = await c.pool.query(
    `${SELECT}, (select count(*)::int from acknowledgements k where k.alarm_id = a.id) as responders
       ${FROM} where a.ended_at is not null order by a.raised_at desc, a.id limit ${PAGE} offset $1`, [(page - 1) * PAGE]);
  const { rows: [all] } = await c.pool.query('select count(*)::int as n from alarms where ended_at is not null');
  return { total: all.n as number, rows: rows.map((r) => ({ ...common(r), note: r.note, responders: r.responders })) };
}

export function adminAlarmRoutes(app: FastifyInstance): void {
  const admin = (req: object) => (req as { admin: AdminSession }).admin;

  app.get('/api/admin/alarms', async (req) => ({ alarms: await current(admin(req).db), platewatch: await linkHealth(admin(req).db) }));

  app.post<{ Params: { id: string }; Body: { note: string } }>('/api/admin/alarms/:id/close',
    { schema: { params: { type: 'object', properties: { id: { type: 'string', format: 'uuid' } } }, body: body({ note: text(500) }) } },
    async (req, reply) => {
      await closeAlarm(admin(req), req.params.id, req.body.note);
      return reply.code(204).send();
    });

  app.get<{ Querystring: { page?: string } }>('/api/admin/records',
    { schema: { querystring: { type: 'object', properties: { page: { type: 'string', pattern: '^[1-9]\\d{0,4}$' } } } } },
    (req) => records(admin(req).db, Number(req.query.page ?? 1)));
}
