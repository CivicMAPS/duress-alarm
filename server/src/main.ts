import { buildApp } from './app.ts';
import { readConfig } from './config.ts';
import { openDatabase } from './db.ts';

const config = readConfig();
const db = await openDatabase(config.databaseUrl, config.databaseCa);
const app = await buildApp(db, config);
await app.listen({ port: config.port, host: '0.0.0.0' });
config.log(`listening on ${config.port}`);

for (const signal of ['SIGTERM', 'SIGINT'] as const) {
  process.once(signal, async () => {
    config.log('stopping');
    await app.close();
    await db.close();
    process.exit(0);
  });
}
