import type { FastifyInstance } from 'fastify';
import type { AdminSession } from '../administrators.ts';
import { listPhones, onePhone, phonesBelow } from '../readiness.ts';
import { Refusal } from '../refusal.ts';
import { VERSION } from './schema.ts';

export function adminPhoneRoutes(app: FastifyInstance): void {
  const client = (req: object) => (req as { admin: AdminSession }).admin.db;

  app.get<{ Querystring: { search?: string; page?: string } }>('/api/admin/phones',
    { schema: { querystring: { type: 'object', properties: { search: { type: 'string', maxLength: 60 }, page: { type: 'string', pattern: '^[1-9]\\d{0,4}$' } } } } },
    (req) => listPhones(client(req), req.query.search ?? '', Number(req.query.page ?? 1)));

  app.get<{ Querystring: { version: string } }>('/api/admin/phones/below',
    { schema: { querystring: { type: 'object', required: ['version'], properties: { version: VERSION } } } },
    async (req) => ({ count: await phonesBelow(client(req), req.query.version) }));

  app.get<{ Params: { id: string } }>('/api/admin/phones/:id',
    { schema: { params: { type: 'object', properties: { id: { type: 'string', format: 'uuid' } } } } },
    async (req) => {
      const phone = await onePhone(client(req), req.params.id);
      if (!phone) throw new Refusal(404, 'not_found');
      return phone;
    });
}
