import { randomBytes } from 'node:crypto';
import { test as base, type Page } from '@playwright/test';
import pg from 'pg';
import WebSocket from 'ws';
import { buildApp } from '../../src/app.ts';
import { createClient, type ClientDb } from '../../src/clients.ts';
import { testConfig } from '../../src/config.ts';
import { openDatabase, type Database } from '../../src/db.ts';
import { hashPassword } from '../../src/passwords.ts';
import { SETUP_KEYS } from '../../src/readiness.ts';
import { codeFrom, signInNew } from '../adminHelpers.ts';

export const SECRET_KEY = randomBytes(32);
export const PASSWORD = 'correct horse battery';
const ADMIN_URL = process.env.DURESS_TEST_DATABASE_URL ?? 'postgres://duress:duress@localhost:5432/postgres';

export interface World {
  url: string; db: Database; client: ClientDb;
  addAdministrator(email: string, name: string, temporary?: boolean): Promise<string>;
  addOfficer(number: string, lastName: string): Promise<string>;
  /** A phone that signs on and reports its settings. */
  phone(number: string, off?: string[]): Promise<WebSocket>;
  /** What a signed-on phone asks the server, such as `alarms`. */
  officer(number: string, path: string, body?: object): Promise<{ alarm: { id: string } }>;
  /** Open the page already signed in. */
  signIn(page: Page): Promise<void>;
  stop(): Promise<void>;
}

/** A real server, database and administrator page for each test. */
export const test = base.extend<{ world: World }>({
  world: async ({}, use) => {
    const name = `duress_page_${randomBytes(6).toString('hex')}`;
    const owner = new pg.Client({ connectionString: ADMIN_URL });
    await owner.connect();
    await owner.query(`create database ${name}`);
    const address = new URL(ADMIN_URL);
    address.pathname = `/${name}`;
    const db = await openDatabase(address.href);
    const client = await db.forClient((await createClient(db, { code: 'EXAMPLE', name: 'Example Council', timeZone: 'Australia/Brisbane' })).id);
    const config = testConfig({ secretKey: SECRET_KEY });
    const app = await buildApp(db, config);
    const url = (await app.listen({ port: 0, host: '127.0.0.1' })).replace('127.0.0.1', 'localhost');
    config.publicUrl = url;
    const hash = await hashPassword(PASSWORD);
    const sockets: WebSocket[] = [];
    const tokens = new Map<string, string>();
    let running = true;
    const stop = async () => { if (running) { running = false; await app.close(); } };
    const insert = async (role: string, lastName: string, display: string | null, number: string | null, email: string, temporary: boolean) =>
      (await client.pool.query<{ id: string }>(
        `insert into accounts (role, last_name, display_name, officer_number, email, password_hash, temporary_until) values ($1, $2, $3, $4, $5, $6, $7) returning id`,
        [role, lastName, display, number, email, hash, temporary ? new Date(Date.now() + 3_600_000) : null])).rows[0]!.id;
    await use({
      url, db, client, stop,
      addAdministrator: (email, display, temporary = false) => insert('administrator', display.split(' ').at(-1)!.toUpperCase(), display, null, email, temporary),
      addOfficer: (number, lastName) => insert('officer', lastName, null, number, `o${number}@example.gov.au`, false),
      async phone(number, off = []) {
        const r = await fetch(`${url}/api/officer/sign-on`, {
          method: 'POST', headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ code: 'EXAMPLE', login: number, password: PASSWORD, appVersion: '1.0.0' }),
        });
        const { token } = await r.json() as { token: string };
        tokens.set(number, token);
        const ws = new WebSocket(`${url.replace('http', 'ws')}/api/officer/live`, { headers: { authorization: `Bearer ${token}` } });
        sockets.push(ws);
        await new Promise<void>((heard) => {
          ws.on('message', (m) => { if (String(m).includes('heard')) heard(); });
          ws.on('open', () => ws.send(JSON.stringify({ type: 'readiness', appVersion: '1.0.0', setup: Object.fromEntries(SETUP_KEYS.map((k) => [k, !off.includes(k)])) })));
        });
        return ws;
      },
      async officer(number, path, body = {}) {
        const r = await fetch(`${url}/api/officer/${path}`, {
          method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${tokens.get(number)}` }, body: JSON.stringify(body),
        });
        if (!r.ok) throw new Error(`${path} ${r.status}`);
        return await r.json() as { alarm: { id: string } };
      },
      async signIn(page) {
        const email = `morgan${randomBytes(3).toString('hex')}@example.gov.au`;
        await insert('administrator', 'MORGAN', 'A. Morgan', null, email, false);
        const { cookie } = await signInNew(app, 'EXAMPLE', email, PASSWORD, url);
        const [cookieName, value] = cookie.split('=') as [string, string];
        await page.context().addCookies([{ name: cookieName, value, url: url.replace('http:', 'https:'), secure: true, httpOnly: true, sameSite: 'Strict' }]);
        await page.goto(url);
        await page.getByRole('heading', { name: 'Officers' }).waitFor();
      },
    });
    for (const s of sockets) s.terminate();
    await stop();
    await db.close();
    await owner.query(`drop database ${name} with (force)`);
    await owner.end();
  },
});
export { codeFrom };
