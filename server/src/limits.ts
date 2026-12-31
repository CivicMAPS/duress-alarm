import { createHmac } from 'node:crypto';
import type { Database } from './db.ts';
import { Refusal } from './refusal.ts';

const MINUTES = 15;
const PER_LOGIN = 10;
const PER_ADDRESS = 100;

/**
 * Slows down guessing. Failures are counted for one login from one address, and for one address.
 * There is deliberately no limit on a login from everywhere: a stranger could use it to lock an
 * officer out.
 */
export class Limits {
  #db: Database;
  #key: Buffer;
  constructor(db: Database, key: Buffer) {
    this.#db = db;
    this.#key = key;
  }

  #hash = (...parts: string[]) => createHmac('sha256', this.#key).update(JSON.stringify(parts)).digest('hex');
  #keys = (address: string, login: string) => [this.#hash('login', address, login.trim().toLowerCase()), this.#hash('address', address)] as const;

  async check(address: string, login: string): Promise<void> {
    const [one, all] = this.#keys(address, login);
    const { rows } = await this.#db.control.query<{ key_hash: string; n: number; wait: number }>(
      `select key_hash, count(*)::int as n,
              ceil(extract(epoch from min(at) + make_interval(mins => $2) - now()))::int as wait
         from failures where key_hash = any($1) and at > now() - make_interval(mins => $2) group by key_hash`,
      [[one, all], MINUTES],
    );
    const over = rows.filter((r) => r.n >= (r.key_hash === one ? PER_LOGIN : PER_ADDRESS));
    if (over.length) throw new Refusal(429, 'too_many_tries', { retryAfterSeconds: Math.max(1, ...over.map((r) => r.wait)) });
  }

  async failed(address: string, login: string): Promise<void> {
    await this.#db.control.query('delete from failures where at < now() - make_interval(mins => $1)', [MINUTES]);
    await this.#db.control.query('insert into failures (key_hash) select unnest($1::text[])', [this.#keys(address, login)]);
  }
}
