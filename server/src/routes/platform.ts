/** What the CivicMAPS Platform server may ask (docs/contracts/platewatch-link-control.md, part 1). */
import { createHash, timingSafeEqual } from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import type { ClientDb } from '../clients.ts';
import type { Config } from '../config.ts';
import type { Database } from '../db.ts';
import type { Limits } from '../limits.ts';
import { linkStatus, makeLink, startUnlink, type Asked } from '../linkControl.ts';
import { Refusal } from '../refusal.ts';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const object = (properties: Record<string, object>) => ({ type: 'object', required: Object.keys(properties), additionalProperties: false, properties });
const ASKED = {
  operator: object({ id: { type: 'string', minLength: 1, maxLength: 100 }, name: { type: 'string', minLength: 1, maxLength: 200 } }),
  reason: { type: 'string', minLength: 3, maxLength: 500 },
};
interface Body { operator: { id: string; name: string }; reason: string }
const asked = (b: Body): Asked => ({ actor: `${b.operator.name} (CivicMAPS)`, operatorId: b.operator.id, reason: b.reason });

export async function platformRoutes(app: FastifyInstance, db: Database, limits: Limits, config: Config): Promise<void> {
  app.addHook('onRequest', async (req) => {
    if (!config.platformKeySha256) throw new Refusal(404, 'not_available');
    const key = /^Bearer (\S+)$/.exec(req.headers.authorization ?? '')?.[1] ?? '';
    if (timingSafeEqual(createHash('sha256').update(key).digest(), Buffer.from(config.platformKeySha256, 'hex'))) return;
    // Counted only for wrong keys, so nobody else's guesses can keep the Platform out.
    await limits.check(req.ip, 'platform key');
    await limits.failed(req.ip, 'platform key');
    throw new Refusal(401, 'platform_key');
  });

  const find = async (id: string): Promise<ClientDb> => {
    if (!UUID.test(id) || !(await db.control.query('select 1 from clients where id = $1', [id])).rowCount) throw new Refusal(404, 'not_found');
    return db.forClient(id);
  };
  const view = async (id: string) => {
    const c = await find(id);
    const { code, name, status } = c.client;
    return { client: { id, code, name, status }, link: await linkStatus(c) };
  };

  app.get('/api/platform/clients', async () => {
    const { rows } = await db.control.query<{ id: string }>('select id from clients order by code');
    const clients = [];
    for (const { id } of rows) clients.push(await view(id));
    return { clients };
  });
  app.get<{ Params: { id: string } }>('/api/platform/clients/:id', (req) => view(req.params.id));

  app.post<{ Params: { id: string }; Body: Body & { council: string; branch: string } }>('/api/platform/clients/:id/link',
    { schema: { body: object({ council: { type: 'string', pattern: '^[a-z][a-z0-9-]{1,15}$' }, branch: { type: 'string', pattern: '^[a-z][a-z0-9-]{1,31}$' }, ...ASKED }) } },
    async (req) => {
      const { council, branch } = req.body;
      await makeLink(db, config, await find(req.params.id), { council, branch }, asked(req.body));
      return view(req.params.id);
    });
  app.post<{ Params: { id: string }; Body: Body & { linkId: string } }>('/api/platform/clients/:id/unlink',
    { schema: { body: object({ linkId: { type: 'string', pattern: UUID.source }, ...ASKED }) } },
    async (req) => {
      await startUnlink(db, await find(req.params.id), req.body.linkId, asked(req.body));
      return view(req.params.id);
    });
}
