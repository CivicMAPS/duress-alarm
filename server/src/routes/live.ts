import type { FastifyInstance, FastifyRequest } from 'fastify';
import type { Database } from '../db.ts';
import type { Live } from '../live.ts';
import { requireOfficer, type OfficerSession } from '../officers.ts';

export function liveRoute(app: FastifyInstance, db: Database, live: Live): void {
  type Signed = FastifyRequest & { officer: OfficerSession };
  app.get('/api/officer/live', {
    websocket: true,
    preValidation: async (req) => { (req as Signed).officer = await requireOfficer(db, req); },
  }, (socket, req) => {
    live.attach(socket, (req as Signed).officer).catch(() => socket.close(1011));
  });
}
