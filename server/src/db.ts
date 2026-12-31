import { readdirSync, readFileSync } from 'node:fs';
import pg from 'pg';
import { clientFromRow, CLIENT_COLUMNS, type ClientDb } from './clients.ts';

export type Queryable = Pick<pg.Pool, 'query'>;

export interface Database {
  /** The shared list of clients. Holds nothing about officers. */
  control: pg.Pool;
  /** One client's own data. Throws when there is no such client. */
  forClient(id: string): Promise<ClientDb>;
  /** A connection outside the pools, for LISTEN. The caller closes it. */
  connect(): Promise<pg.Client>;
  /** Create the schema of a new client and bring it up to date. */
  prepareClient(id: string): Promise<void>;
  close(): Promise<void>;
}

const CONTROL = 'duress_control';
const MIGRATION_LOCK = 727301;
/** A query unanswered for this long means the database is gone, so its connection is given up. */
const QUERY_MS = 5_000;
const MIGRATION_MS = 10 * 60_000;

export function schemaFor(clientId: string): string {
  if (!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(clientId)) throw new Error('Not a client id.');
  return `duress_${clientId.replaceAll('-', '')}`;
}

/** Create the schema if needed and apply its missing migrations, one server at a time. */
async function migrate(base: pg.ClientConfig, schema: string, folder: 'control' | 'client'): Promise<void> {
  const dir = new URL(`./migrations/${folder}/`, import.meta.url);
  // Its own connection, because a migration may take far longer than a request is allowed.
  const c = new pg.Client({ ...base, query_timeout: MIGRATION_MS, options: `-c search_path=${schema}` });
  c.on('error', () => undefined);
  try {
    await c.connect();
    await c.query('begin');
    await c.query('select pg_advisory_xact_lock($1)', [MIGRATION_LOCK]);
    await c.query(`create schema if not exists ${schema}`);
    await c.query('create table if not exists schema_migrations (id text primary key, applied_at timestamptz not null default now())');
    const done = new Set((await c.query<{ id: string }>('select id from schema_migrations')).rows.map((r) => r.id));
    for (const file of readdirSync(dir).filter((f) => f.endsWith('.sql')).sort()) {
      if (done.has(file)) continue;
      await c.query(readFileSync(new URL(file, dir), 'utf8'));
      await c.query('insert into schema_migrations (id) values ($1)', [file]);
    }
    await c.query('commit');
  } finally {
    // Closing without a commit undoes everything above.
    await c.end().catch(() => undefined);
  }
}

export async function openDatabase(url?: string, ca?: string): Promise<Database> {
  const base: pg.PoolConfig = {
    ...(url ? { connectionString: url } : {}),
    ...(ca ? { ssl: { ca, rejectUnauthorized: true } } : {}),
    connectionTimeoutMillis: 5_000,
    query_timeout: QUERY_MS,
    keepAlive: true,
  };
  const pools = new Map<string, pg.Pool>();
  const open = (schema: string, max: number) => {
    let pool = pools.get(schema);
    if (!pool) {
      // Fixed for every connection, so no query can forget which client it belongs to.
      pool = new pg.Pool({ ...base, max, options: `-c search_path=${schema}` });
      // A connection lost while idle is replaced on next use. Without this, Node would stop.
      pool.on('error', () => undefined);
      pools.set(schema, pool);
    }
    return pool;
  };
  const control = open(CONTROL, 4);
  const prepareClient = (id: string) => migrate(base, schemaFor(id), 'client');
  const close = async () => { await Promise.all([...pools.values()].map((p) => p.end())); };

  try {
    await migrate(base, CONTROL, 'control');
    for (const { id } of (await control.query<{ id: string }>('select id from clients order by created_at')).rows) await prepareClient(id);
  } catch (e) {
    await close();
    throw e;
  }
  return {
    control,
    prepareClient,
    close,
    async forClient(id) {
      const { rows } = await control.query(`select ${CLIENT_COLUMNS} from clients where id = $1`, [id]);
      if (!rows[0]) throw new Error('No such client.');
      return { client: clientFromRow(rows[0]), pool: open(schemaFor(id), 8) };
    },
    async connect() {
      const c = new pg.Client({ ...base, application_name: 'duress-listen' });
      await c.connect();
      return c;
    },
  };
}

export async function tx<T>(pool: pg.Pool, work: (c: pg.PoolClient) => Promise<T>): Promise<T> {
  const c = await pool.connect();
  let broken: Error | undefined;
  // Without this, Node would stop when the connection is lost during the work.
  const lost = (e: Error) => { broken = e; };
  c.on('error', lost);
  try {
    await c.query('begin');
    const out = await work(c);
    await c.query('commit');
    return out;
  } catch (e) {
    // A silent database would not answer a rollback either. Closing the connection undoes the work.
    if ((e as Error).message === 'Query read timeout') broken ??= e as Error;
    if (!broken) await c.query('rollback').catch(lost);
    throw e;
  } finally {
    c.off('error', lost);
    c.release(broken);
  }
}
