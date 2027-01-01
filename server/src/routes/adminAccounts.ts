import type { FastifyInstance } from 'fastify';
import {
  changeAccount, changeSettings, createAccount, listAdministrators, readSettings, resetAuthenticator, resetPassword,
  type AccountChange, type AccountInput,
} from '../accounts.ts';
import type { AdminSession } from '../administrators.ts';
import type { Config } from '../config.ts';
import { switchLink } from '../platewatch.ts';
import { body, text, VERSION } from './schema.ts';

const number = { type: 'string', pattern: '^[A-Za-z0-9-]{1,12}$' };
const email = { type: 'string', maxLength: 254, pattern: '^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$' };
const params = { type: 'object', properties: { id: { type: 'string', pattern: '^[0-9a-f-]{36}$', format: 'uuid' } } };
type Id = { Params: { id: string } };

/** `app` already requires an administrator (app.ts), before any request is looked at. */
export function adminAccountRoutes(app: FastifyInstance, config: Config): void {
  const admin = (req: object) => (req as { admin: AdminSession }).admin;

  app.post<{ Body: AccountInput }>('/api/admin/accounts',
    { schema: { body: body({ role: { enum: ['officer', 'administrator'] }, lastName: text(60), email }, { displayName: text(60), number }) } },
    async (req, reply) => reply.code(201).send(await createAccount(admin(req), req.body)));

  app.patch<Id & { Body: AccountChange }>('/api/admin/accounts/:id',
    { schema: { params, body: body({}, { lastName: text(60), displayName: text(60), number, email, disabled: { type: 'boolean' } }) } },
    async (req, reply) => {
      await changeAccount(admin(req), req.params.id, req.body);
      return reply.code(204).send();
    });

  app.post<Id>('/api/admin/accounts/:id/reset-password', { schema: { params } }, (req) => resetPassword(admin(req), req.params.id));

  app.post<Id>('/api/admin/accounts/:id/reset-authenticator', { schema: { params } }, async (req, reply) => {
    await resetAuthenticator(admin(req), req.params.id);
    return reply.code(204).send();
  });

  app.get('/api/admin/administrators', async (req) => ({ rows: await listAdministrators(admin(req)) }));
  app.put<{ Body: { on: boolean } }>('/api/admin/platewatch', { schema: { body: body({ on: { type: 'boolean' } }) } }, async (req, reply) => {
    await switchLink(admin(req), config, req.body.on);
    return reply.code(204).send();
  });

  app.get('/api/admin/settings', (req) => readSettings(admin(req)));

  app.put<{ Body: { minAppVersion?: string; recoveryName?: string; recoveryContact?: string } }>('/api/admin/settings',
    { schema: { body: body({}, { minAppVersion: VERSION, recoveryName: text(100), recoveryContact: text(254) }) } },
    async (req, reply) => {
      await changeSettings(admin(req), req.body);
      return reply.code(204).send();
    });
}
