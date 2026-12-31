import type { FastifyInstance } from 'fastify';
import { AdminSignIn, COOKIE, requireAdministrator } from '../administrators.ts';
import type { Config } from '../config.ts';
import type { Database } from '../db.ts';
import type { Limits } from '../limits.ts';
import { body, text } from './schema.ts';

const cookie = { path: '/', httpOnly: true, secure: true, sameSite: 'strict' as const };

export function adminSessionRoutes(app: FastifyInstance, db: Database, limits: Limits, config: Config): void {
  const signIn = new AdminSignIn(db, limits, config);
  const challenge = text(200);

  app.post<{ Body: { code: string; email: string; password: string } }>('/api/admin/sign-in',
    { schema: { body: body({ code: text(40), email: text(254), password: text(256) }) } },
    (req) => signIn.start({ ...req.body, address: req.ip }));

  app.post<{ Body: { challenge: string; newPassword: string } }>('/api/admin/new-password',
    { schema: { body: body({ challenge, newPassword: text(1000) }) } },
    (req) => signIn.newPassword(req.body.challenge, req.body.newPassword));

  app.post<{ Body: { challenge: string } }>('/api/admin/enrol', { schema: { body: body({ challenge }) } },
    (req) => signIn.enrol(req.body.challenge));

  app.post<{ Body: { challenge: string; totp: string } }>('/api/admin/verify',
    { schema: { body: body({ challenge, totp: text(20) }) } },
    async (req, reply) => {
      const token = await signIn.verify(req.body.challenge, req.body.totp.replaceAll(' ', ''));
      return reply.setCookie(COOKIE, token, cookie).code(204).send();
    });

  app.post('/api/admin/sign-out', async (req, reply) => {
    const s = await requireAdministrator(db, req);
    await s.db.pool.query("update sessions set ended_at = now(), ended_reason = 'signed_off' where id = $1", [s.sessionId]);
    return reply.clearCookie(COOKIE, cookie).code(204).send();
  });

  app.get('/api/admin/me', async (req) => {
    const s = await requireAdministrator(db, req);
    const { name: clientName, timeZone, status } = s.db.client;
    return { id: s.admin.id, name: s.admin.name, clientName, timeZone, underReview: status === 'review' };
  });
}
