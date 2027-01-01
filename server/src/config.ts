import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { googleRouter, type Router } from './routes.ts';

export interface Config {
  port: number;
  /** Where the administrator page is served from: requests from any other origin are refused. */
  publicUrl: string;
  /** 32 bytes that seal administrators' authenticator secrets. */
  secretKey: Buffer;
  /** Network ranges of the load balancer, comma separated. Only these may say who the caller is. */
  trustedProxies?: string;
  /** How often phones are checked. One that misses two checks is dropped. */
  pingMs: number;
  /** Finds routes. Without it there are straight-line distances only. */
  router?: Router;
  /** How often PlateWatch is asked, and how long it has to answer. */
  linkMs: number;
  linkTimeoutMs: number;
  databaseUrl?: string;
  databaseCa?: string;
  log: (line: string) => void;
}

const need = (env: NodeJS.ProcessEnv, name: string): string => {
  const value = env[name];
  if (!value) throw new Error(`${name} is not set.`);
  return value;
};

// Secrets Manager makes text, not bytes: 64 hexadecimal characters.
export function readSecretKey(env: NodeJS.ProcessEnv = process.env): Buffer {
  const key = need(env, 'DURESS_SECRET_KEY');
  if (!/^[0-9a-f]{64}$/i.test(key)) throw new Error('DURESS_SECRET_KEY must be 64 hexadecimal characters.');
  return Buffer.from(key, 'hex');
}

export function readConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const secretKey = readSecretKey(env);
  const log = (line: string) => console.log(line);
  // AWS makes the secret with this text in it, until someone enters the key.
  const routesKey = env.DURESS_ROUTES_KEY?.trim();
  return {
    port: Number(env.PORT ?? 8787),
    publicUrl: new URL(need(env, 'DURESS_PUBLIC_URL')).origin,
    secretKey,
    ...(env.DURESS_TRUSTED_PROXIES ? { trustedProxies: env.DURESS_TRUSTED_PROXIES } : {}),
    pingMs: 30_000,
    linkMs: 2_000,
    linkTimeoutMs: 5_000,
    ...(routesKey && routesKey !== 'not-set' ? { router: googleRouter(routesKey, log) } : {}),
    ...databaseConfig(env),
    log,
  };
}

/** The database settings alone, for the commands. Without a URL, `pg` reads PGHOST and the rest. */
export function databaseConfig(env: NodeJS.ProcessEnv = process.env): { databaseUrl?: string; databaseCa?: string } {
  return {
    ...(env.DATABASE_URL ? { databaseUrl: env.DATABASE_URL } : {}),
    ...(env.DURESS_DB_CA_FILE ? { databaseCa: readFileSync(env.DURESS_DB_CA_FILE, 'utf8') } : {}),
  };
}

export function testConfig(change: Partial<Config> = {}): Config {
  return { port: 0, publicUrl: 'https://duress.test', secretKey: randomBytes(32), pingMs: 30_000, linkMs: 2_000, linkTimeoutMs: 5_000, log: () => {}, ...change };
}
