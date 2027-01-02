import { existsSync } from 'node:fs';
import type { Socket } from 'node:net';
import { fileURLToPath } from 'node:url';
import cookie from '@fastify/cookie';
import serveFiles from '@fastify/static';
import websocket from '@fastify/websocket';
import Fastify, { type FastifyInstance } from 'fastify';
import { requireAdministrator, type AdminSession } from './administrators.ts';
import type { Config } from './config.ts';
import type { Database } from './db.ts';
import { Live } from './live.ts';
import { Limits } from './limits.ts';
import { PlateWatch } from './platewatch.ts';
import { Refusal } from './refusal.ts';
import { adminAccountRoutes } from './routes/adminAccounts.ts';
import { adminAlarmRoutes } from './routes/adminAlarms.ts';
import { adminSessionRoutes } from './routes/adminSession.ts';
import { adminPhoneRoutes } from './routes/adminPhones.ts';
import { liveRoute } from './routes/live.ts';
import { officerRoutes } from './routes/officer.ts';
import { officerAlarmRoutes } from './routes/officerAlarms.ts';
import { platformRoutes } from './routes/platform.ts';

const PAGE = fileURLToPath(new URL('../dist-admin', import.meta.url));
const HEADERS = {
  'content-security-policy': "default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'",
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  'strict-transport-security': 'max-age=31536000',
};

export async function buildApp(db: Database, config: Config): Promise<FastifyInstance> {
  // A hop count is not enough here: Fastify ignores it, and every caller would share one address.
  // Fastify's own request log holds addresses and full URLs, so it stays off.
  const app = Fastify({ logger: false, trustProxy: config.trustedProxies ?? false, bodyLimit: 16 * 1024,
    ajv: { customOptions: { coerceTypes: false, removeAdditional: false } } });

  // Browsers open spare connections and send nothing. Node does not count those as idle, so one of
  // them would keep a stopping server waiting and hold up a deploy.
  const silent = new Set<Socket>();
  let stopping = false;
  app.server.on('connection', (socket) => {
    silent.add(socket);
    socket.once('close', () => silent.delete(socket));
  });
  app.server.on('request', (req) => silent.delete(req.socket));
  app.server.on('upgrade', (req) => silent.delete(req.socket as Socket));
  app.addHook('preClose', async () => {
    stopping = true;
    for (const socket of silent) socket.destroy();
    // Longer than any answer takes, and well inside the 30 seconds AWS allows.
    setTimeout(() => app.server.closeAllConnections(), 10_000).unref();
  });

  app.addHook('onResponse', async (req, reply) => {
    const route = req.routeOptions.url ?? 'unknown';
    if (route !== '/api/health') config.log(`${req.method} ${route} ${reply.statusCode} ${Math.round(reply.elapsedTime)} ms`);
  });
  app.setErrorHandler((error: Error & { statusCode?: number; code?: string }, req, reply) => {
    if (error instanceof Refusal) return reply.code(error.status).send(error.body);
    const status = error.statusCode ?? 500;
    if (status < 500) return reply.code(status).send({ error: 'bad_request' });
    // The message can quote the data that failed, so only the kind of error is logged.
    config.log(`error ${req.routeOptions.url ?? 'unknown'} ${error.name} ${error.code ?? ''}`);
    return reply.code(500).send({ error: 'server_problem' });
  });
  app.addHook('onSend', async (_req, reply) => {
    reply.headers(HEADERS);
    // Otherwise the connection stays open for another request that this server will not take.
    if (stopping) reply.header('connection', 'close');
    if (!reply.hasHeader('cache-control')) reply.header('cache-control', 'no-store');
  });

  app.get('/api/health', async (_req, reply) => {
    const late = new Promise((_, fail) => { setTimeout(() => fail(new Error('late')), 1_000).unref(); });
    try {
      await Promise.race([db.control.query('select 1'), late]);
      return { ok: true };
    } catch {
      return reply.code(503).send({ ok: false });
    }
  });
  await app.register(cookie);
  await app.register(websocket, { options: { maxPayload: 4_096 } });
  // The browser says which site a change came from. Only our own page may make one.
  app.addHook('onRequest', async (req) => {
    if (req.routeOptions.url?.startsWith('/api/admin/') && req.method !== 'GET' && req.headers.origin !== config.publicUrl) throw new Refusal(403, 'wrong_origin');
  });
  const limits = new Limits(db, config.secretKey);
  officerRoutes(app, db, limits);
  officerAlarmRoutes(app, db);
  const plateWatch = new PlateWatch(db, config);
  const live = new Live(db, config, (client) => plateWatch.changed(client));
  await app.register(async (phones) => liveRoute(phones, db, live));
  app.addHook('onReady', async () => { await live.start(); plateWatch.start(); });
  app.addHook('onClose', async () => { plateWatch.stop(); await live.stop(); });
  adminSessionRoutes(app, db, limits, config);
  await app.register(async (admin) => {
    admin.addHook('preValidation', async (req) => {
      (req as typeof req & { admin: AdminSession }).admin = await requireAdministrator(db, req);
    });
    adminAccountRoutes(admin, config);
    adminPhoneRoutes(admin);
    adminAlarmRoutes(admin);
  });
  await app.register((platform) => platformRoutes(platform, db, limits, config));
  // Built by `npm run build`. The server's own tests run without it.
  if (existsSync(PAGE)) {
    await app.register(serveFiles, {
      root: PAGE, wildcard: false, cacheControl: false,
      // Names under assets change with their contents, so browsers may keep them.
      setHeaders: (reply, path) => { reply.header('cache-control', path.includes('/assets/') ? 'public, max-age=31536000, immutable' : 'no-cache'); },
    });
  }
  return app;
}
