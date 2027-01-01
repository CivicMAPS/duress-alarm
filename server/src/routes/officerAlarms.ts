import type { FastifyInstance } from 'fastify';
import { acknowledge, cancelAlarm, OUTCOMES, raiseAlarm, type Outcome } from '../alarms.ts';
import type { Database } from '../db.ts';
import { requireOfficer } from '../officers.ts';

export function officerAlarmRoutes(app: FastifyInstance, db: Database): void {
  // No rules on the contents: an alarm is never turned away for how it was written.
  app.post<{ Body: { phoneId?: unknown; by?: unknown } | null }>('/api/officer/alarms',
    async (req) => raiseAlarm(await requireOfficer(db, req), req.body?.phoneId, req.body?.by === 'volume' ? 'volume' : 'button'));

  app.post<{ Params: { id: string } }>('/api/officer/alarms/:id/acknowledge',
    async (req) => acknowledge(await requireOfficer(db, req), req.params.id));

  app.post<{ Body: { phoneId?: unknown; outcome: Outcome } }>('/api/officer/alarms/cancel',
    { schema: { body: { type: 'object', required: ['outcome'], properties: { outcome: { enum: OUTCOMES } } } } },
    async (req) => cancelAlarm(await requireOfficer(db, req), req.body.phoneId, req.body.outcome));
}
