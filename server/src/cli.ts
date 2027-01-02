/** Commands CivicMAPS staff use to set up and support a client. See README.md. */
import { randomBytes } from 'node:crypto';
import { parseArgs } from 'node:util';
import { record } from './audit.ts';
import { createClient, findClientByCode, type ClientDb } from './clients.ts';
import { databaseConfig, readSecretKey } from './config.ts';
import { openDatabase, tx, type Database } from './db.ts';
import { endSessions } from './officers.ts';
import { hashPassword, TEMPORARY_HOURS, temporaryPassword } from './passwords.ts';
import { keyHash, linkStatus, setLink, startUnlink } from './linkControl.ts';

const HELP = `Commands:
  make-password
  create-client --code --name --time-zone --admin-email --admin-name --admin-hash
  reset-administrator --code --email --hash
  set-client --code [--status active|review] [--platewatch on|off]
  link-platewatch --code --url
  unlink-platewatch --code --reason
  list-clients`;

const [command, ...rest] = process.argv.slice(2);

function options<K extends string>(required: K[], optional: string[] = []): Record<K, string> & Record<string, string | undefined> {
  const { values } = parseArgs({ args: rest, options: Object.fromEntries([...required, ...optional].map((n) => [n, { type: 'string' as const }])) });
  const missing = required.filter((n) => !values[n]);
  if (missing.length) throw new Error(`Missing ${missing.map((n) => `--${n}`).join(', ')}`);
  return values as Record<K, string> & Record<string, string | undefined>;
}

function checkHash(hash: string): string {
  if (!/^[a-f0-9]{32}:[a-f0-9]{128}$/.test(hash)) throw new Error('That is not a password hash. Run make-password and use the hash it prints.');
  return hash;
}

function pick(name: string, value: string | undefined, allowed: string[]): string | undefined {
  if (value !== undefined && !allowed.includes(value)) throw new Error(`--${name} must be ${allowed.join(' or ')}.`);
  return value;
}

async function clientNamed(db: Database, code: string): Promise<ClientDb> {
  const client = await findClientByCode(db, code);
  if (!client) throw new Error(`No client has the code ${code}.`);
  return client;
}

const commands: Record<string, (db: Database) => Promise<string>> = {
  async 'create-client'(db) {
    const o = options(['code', 'name', 'time-zone', 'admin-email', 'admin-name', 'admin-hash']);
    const hash = checkHash(o['admin-hash']);
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(o['admin-email'])) throw new Error('--admin-email is not an email address.');
    const made = await createClient(db, { code: o.code, name: o.name, timeZone: o['time-zone'] }, true);
    const { pool } = await db.forClient(made.id);
    await tx(pool, async (c) => {
      const { rows } = await c.query<{ id: string }>(
        `insert into accounts (role, last_name, display_name, email, password_hash, temporary_until)
         values ('administrator', $1, $2, $3, $4, now() + make_interval(hours => $5)) returning id`,
        [o['admin-name'].trim().split(' ').at(-1)!.toUpperCase(), o['admin-name'].trim(), o['admin-email'].trim(), hash, TEMPORARY_HOURS]);
      await record(c, { actor: 'CivicMAPS', action: 'account_created', subject: rows[0]!.id, detail: { role: 'administrator' } });
    });
    return `Created ${made.code}. The temporary password works for ${TEMPORARY_HOURS} hours.`;
  },

  async 'reset-administrator'(db) {
    const o = options(['code', 'email', 'hash']);
    const hash = checkHash(o.hash);
    const { pool } = await clientNamed(db, o.code);
    await tx(pool, async (c) => {
      const { rows } = await c.query<{ id: string }>(
        `update accounts set password_hash = $2, temporary_until = now() + make_interval(hours => $3), totp_secret = null, totp_last_step = null, disabled_at = null
          where role = 'administrator' and lower(email) = lower($1) returning id`, [o.email.trim(), hash, TEMPORARY_HOURS]);
      if (!rows[0]) throw new Error('No administrator of that client has that email.');
      await c.query('delete from challenges where account_id = $1', [rows[0].id]);
      await endSessions(c, rows[0].id, 'reset');
      await record(c, { actor: 'CivicMAPS', action: 'administrator_reset', subject: rows[0].id });
    });
    return `Reset. The temporary password works for ${TEMPORARY_HOURS} hours, and the authenticator is set up again.`;
  },

  async 'set-client'(db) {
    const o = options(['code'], ['status', 'platewatch']);
    const status = pick('status', o.status, ['active', 'review']);
    const platewatch = pick('platewatch', o.platewatch, ['on', 'off']);
    if (!status && !platewatch) throw new Error('Nothing to change. Use --status or --platewatch.');
    const { client, pool } = await clientNamed(db, o.code);
    await db.control.query('update clients set status = coalesce($2, status), licensed_platewatch = coalesce($3, licensed_platewatch) where id = $1',
      [client.id, status ?? null, platewatch ? platewatch === 'on' : null]);
    // Or sharing would start again by itself when the licence returns.
    if (platewatch === 'off') await pool.query('update platewatch_link set enabled = false');
    await record(pool, { actor: 'CivicMAPS', action: 'service_changed', detail: { status, platewatch } });
    return 'Changed.';
  },

  async 'link-platewatch'(db) {
    const o = options(['code', 'url']);
    const url = new URL(o.url);
    const [, council, branch] = /^\/api\/duress-link\/([a-z0-9-]+)\/([a-z0-9-]+)$/.exec(url.pathname) ?? [];
    if (url.protocol !== 'https:' || !council) throw new Error('--url is https://<PlateWatch server>/api/duress-link/<council>/<branch>');
    const secret = readSecretKey(), c = await clientNamed(db, o.code);
    const key = randomBytes(32).toString('base64url');
    await setLink(c, secret, url.href, key);
    await record(c.pool, { actor: 'CivicMAPS', action: 'platewatch_link_key' });
    return `Saved. Now run this on the PlateWatch server:\n  duress-link --council ${council} --branch ${branch} --key-sha256 ${keyHash(key)}`;
  },

  async 'unlink-platewatch'(db) {
    const o = options(['code', 'reason']);
    const c = await clientNamed(db, o.code);
    if (!(await startUnlink(db, c, null, { actor: 'CivicMAPS', reason: o.reason }))) return 'Not linked.';
    const { openSharedAlarms, problem } = await linkStatus(c);
    return `Unlinking. Nothing new is shared. Shared alarms still open: ${openSharedAlarms}.${problem === 'platewatch_unreachable' ? ' PlateWatch does not answer.' : ''} The server finishes this by itself. Run this again to see whether it is done.`;
  },

  async 'list-clients'(db) {
    const { rows } = await db.control.query('select code, status, licensed_platewatch as pw from clients order by code');
    return rows.map((r) => `${r.code.padEnd(20)} ${r.status.padEnd(7)} PlateWatch ${r.pw ? 'on' : 'off'}`).join('\n') || 'No clients yet.';
  },
};

try {
  if (command === 'make-password') {
    const password = temporaryPassword();
    console.log(`Password: ${password}\nHash: ${await hashPassword(password)}`);
  } else {
    const work = commands[command ?? ''];
    if (!work) throw new Error(HELP);
    const { databaseUrl, databaseCa } = databaseConfig();
    const db = await openDatabase(databaseUrl, databaseCa);
    try {
      console.log(await work(db));
    } finally {
      await db.close();
    }
  }
} catch (e) {
  console.error((e as Error).message);
  process.exitCode = 1;
}
