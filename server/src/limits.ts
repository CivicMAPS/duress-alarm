import { createHmac } from 'node:crypto';
import type { Database } from './db.ts';
import { Refusal } from './refusal.ts';

const MINUTES = 15;
const PER_LOGIN = 10;
const PER_ADDRESS = 100;
const CODES_PER_ACCOUNT = 20;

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
  #login = (address: string, login: string) => [
    { key: this.#hash('login', address, login.trim().toLowerCase()), most: PER_LOGIN },
    { key: this.#hash('address', address), most: PER_ADDRESS },
  ];
  #codes = (accountId: string) => [{ key: this.#hash('codes', accountId), most: CODES_PER_ACCOUNT }];

  check = (address: string, login: string) => this.#check(this.#login(address, login));
  failed = (address: string, login: string) => this.#failed(this.#login(address, login));
  /** Wrong authenticator codes, from any address. Only someone who knows the password can cause these. */
  checkCodes = (accountId: string) => this.#check(this.#codes(accountId));
  codeFailed = (accountId: string) => this.#failed(this.#codes(accountId));

  async #check(limits: { key: string; most: number }[]): Promise<void> {
    const { rows } = await this.#db.control.query<{ key_hash: string; n: number; wait: number }>(
      `select key_hash, count(*)::int as n,
              ceil(extract(epoch from min(at) + make_interval(mins => $2) - now()))::int as wait
         from failures where key_hash = any($1) and at > now() - make_interval(mins => $2) group by key_hash`,
      [limits.map((l) => l.key), MINUTES],
    );
    const over = rows.filter((r) => limits.some((l) => l.key === r.key_hash && r.n >= l.most));
    if (over.length) throw new Refusal(429, 'too_many_tries', { retryAfterSeconds: Math.max(1, ...over.map((r) => r.wait)) });
  }

  async #failed(limits: { key: string }[]): Promise<void> {
    await this.#db.control.query('delete from failures where at < now() - make_interval(mins => $1)', [MINUTES]);
    await this.#db.control.query('insert into failures (key_hash) select unnest($1::text[])', [limits.map((l) => l.key)]);
  }
}
