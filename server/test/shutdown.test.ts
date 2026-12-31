import net, { type AddressInfo } from 'node:net';
import { beforeAll, expect, test } from 'vitest';
import { buildApp } from '../src/app.ts';
import { testConfig } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { freshDatabase } from './helpers.ts';

let db: Database;
beforeAll(async () => { ({ db } = await freshDatabase()); });

const within = (ms: number, work: Promise<unknown>) =>
  Promise.race([work.then(() => 'closed'), new Promise((r) => { setTimeout(() => r('still open'), ms).unref(); })]);

test.each([
  ['sends nothing, as a browser\'s spare one does', ''],
  ['never finishes its request', 'GET /api/health HTTP/1.1\r\nHost: x\r\n'],
])('a connection that %s does not hold up a deploy', async (_name, sent) => {
  const app = await buildApp(db, testConfig());
  await app.listen({ port: 0, host: '127.0.0.1' });
  const arrived = new Promise((r) => app.server.once('connection', r));
  const socket = net.connect((app.server.address() as AddressInfo).port, '127.0.0.1', () => { if (sent) socket.write(sent); });
  socket.on('error', () => undefined);
  await arrived;
  expect(await within(2_000, app.close())).toBe('closed');
  socket.destroy();
});

test('a request already being answered is finished first', async () => {
  const app = await buildApp(db, testConfig());
  let started!: () => void;
  const begun = new Promise<void>((r) => { started = r; });
  app.get('/slow', async () => { started(); await new Promise((r) => setTimeout(r, 300)); return 'finished'; });
  const url = await app.listen({ port: 0, host: '127.0.0.1' });
  const answer = fetch(`${url}/slow`).then((r) => r.text());
  await begun;
  expect(await within(2_000, app.close())).toBe('closed');
  expect(await answer).toBe('finished');
});
