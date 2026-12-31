import type { FastifyInstance } from 'fastify';
import type { Database } from '../db.ts';
import type { Limits } from '../limits.ts';
import { changePassword, minAppVersion, requireOfficer, signOff, signOn } from '../officers.ts';
import { body, text, VERSION } from './schema.ts';

export function officerRoutes(app: FastifyInstance, db: Database, limits: Limits): void {
  app.post<{ Body: { code: string; login: string; password: string; newPassword?: string; appVersion: string } }>(
    '/api/officer/sign-on',
    { schema: { body: body({ code: text(40), login: text(254), password: text(256), appVersion: VERSION }, { newPassword: { type: 'string', maxLength: 1000 } }) } },
    async (req) => {
      const { token, client, officer } = await signOn(db, limits, { ...req.body, address: req.ip });
      return { token, officer: { lastName: officer.lastName, number: officer.number }, clientName: client.client.name, minAppVersion: await minAppVersion(client) };
    },
  );

  app.get('/api/officer/me', async (req) => {
    const s = await requireOfficer(db, req);
    return { officer: { lastName: s.officer.lastName, number: s.officer.number }, clientName: s.db.client.name, minAppVersion: await minAppVersion(s.db) };
  });

  app.post('/api/officer/sign-off', async (req, reply) => {
    await signOff(db, req);
    return reply.code(204).send();
  });

  app.post<{ Body: { password: string; newPassword: string } }>(
    '/api/officer/password',
    { schema: { body: body({ password: text(256), newPassword: text(1000) }) } },
    async (req, reply) => {
      await changePassword(await requireOfficer(db, req), limits, req.ip, req.body.password, req.body.newPassword);
      return reply.code(204).send();
    },
  );
}
