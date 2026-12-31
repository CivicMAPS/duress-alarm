# Accounts, Administrator Page and Phone Readiness Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An administrator can create officers and see which phones are ready, and an officer can sign on, set up the phone and stay connected.

**Architecture:** One Node.js server serves the officer API, a WebSocket and the administrator page. PostgreSQL holds a small shared control schema and one schema per client. The Android app is new code in `android/` that reuses rules proven in `trial/`. Raising and receiving alarms is the next plan, so this app never claims that alarms work.

**Tech Stack:** Node 26 (22.18 or later also works) running TypeScript directly, Fastify 5.12, `@fastify/websocket`, `pg` 8.23, Vitest 5; React 19 and Vite 8; PostgreSQL 16; CDK 2.280; Kotlin 2.5.0, AGP 9.5.3, Gradle 9.9.4, Compose BOM 2026.12.00, OkHttp 5.5.1, kotlinx.serialization 1.13.0, Robolectric 4.18.1, Roborazzi 1.85.0.

**Spec:** `docs/superpowers/specs/2026-12-31-duress-alarm-design.md`. **Screens:** `docs/design/index.html` (numbers such as B2 refer to it).

## Global Constraints

- `minSdk` 36, `targetSdk` 37, `compileSdk` 37.2, Java 21. AWS region `ap-southeast-2`.
- The app must not declare accessibility, notification listener or SMS access (Play Protect blocks it).
- Colours, type, spacing and icons come from `docs/design/civicmaps-tokens.css` and `icons.js`. Red `#DC2626` is for a live alarm and the SOS button only. Gold is never a button colour.
- Touch targets are at least 44 dp. Text contrast meets WCAG AA. Every status shows colour, icon and text.
- Copy: Australian English, sentence case, no exclamation marks, no emoji, capitals only in status badges. Dates `DD/MM/YYYY`.
- No client can read or change another client's data. Every client has its own accounts and schema.
- A client whose service is under review can still sign on, connect and set up phones. Only new accounts and optional extras stop.
- No location is read, sent or stored anywhere in this plan.
- Logs never contain names, officer numbers, emails, passwords, tokens or codes.
- The repository is public: test data uses invented people only, and no keys or passwords are committed.
- Until alarms are built, no screen says **Ready** or "can send and receive alarms".

## Review Focus

1. A whole shift signs on in the same minute: nobody is refused because password checks are busy (Task 2).
2. The phone loses signal or the server is replaced during a deploy: it reconnects by itself and is not signed off (Tasks 5 and 11).
3. The officer turns a permission off weeks after setup: the phone and the administrator page both show it (Tasks 5, 10 and 11).
4. An administrator loses their authenticator or locks themselves out: there is a safe way back in (Tasks 4 and 6).
5. Two people sign on to one account, or a request is repeated: exactly one phone is signed on and the other says so (Tasks 2 and 5).

## Decisions made in this plan

- **Organisation code at sign-on.** Officer numbers repeat between clients. The phone remembers the code after the first use.
- **Email or officer number, any time.** The CivicMAPS rule that the first sign-on each day needs an email is not used: it slows sign-on for a safety app.
- **One phone per officer.** Signing on elsewhere signs the first phone off, and it says so (B5).
- **One role per account.** An administrator who is also an officer has two accounts.
- **Officer sessions do not expire.** They end by signing off, being replaced, a password reset or being disabled. Administrator sessions end after 30 minutes idle or 12 hours.
- **The PlateWatch switch is shown locked** with "Not available yet", because the link is built in step 6.

## Files

| Path | Responsibility |
|---|---|
| `server/src/config.ts`, `db.ts`, `clients.ts`, `migrations/` | Settings, pools, migrations, client registry |
| `server/src/passwords.ts`, `totp.ts`, `tokens.ts`, `limits.ts` | Security building blocks |
| `server/src/officers.ts`, `administrators.ts`, `readiness.ts`, `audit.ts` | Rules, no HTTP |
| `server/src/app.ts`, `routes/*.ts`, `live.ts`, `main.ts`, `cli.ts` | HTTP, WebSocket, start-up, CivicMAPS commands |
| `server/admin/` | Administrator page |
| `deploy/aws/` | CDK stack |
| `android/app/src/main/java/com/civicmaps/duress/{ui,session,setup,live}/` | The app |

---

### Task 1: Server, database and separate clients

**Files:**
- Create: `server/package.json`, `server/tsconfig.json`, `server/src/{config,db,clients,app,main}.ts`, `server/src/migrations/control/001_clients.sql`, `server/src/migrations/client/001_accounts.sql`, `.github/workflows/server.yml`
- Test: `server/test/{helpers,clients}.test.ts` (`helpers.ts` creates a throwaway database per test file from `DURESS_TEST_DATABASE_URL`)

**Interfaces:**
- Produces:
  - `openDatabase(url: string, ca?: string): Promise<Database>` with `control: pg.Pool`, `forClient(id: string): Promise<ClientDb>`, `close()`
  - `interface Client { id: string; code: string; name: string; timeZone: string; status: 'active' | 'review'; licensedPlateWatch: boolean }`
  - `interface ClientDb { client: Client; pool: pg.Pool }`; the pool's `search_path` is fixed to that client's schema
  - `createClient(db, { code, name, timeZone }): Promise<Client>`, `findClientByCode(db, code): Promise<ClientDb | null>` (case-insensitive)
  - `buildApp(db: Database, config: Config): Promise<FastifyInstance>`

Control table `clients`: the fields above, code matching `^[A-Z0-9-]{3,20}$` and unique. Schemas are `duress_control` and `duress_<id without hyphens>`. The first client migration holds every table in this plan:

| Table | Columns |
|---|---|
| `accounts` | `id`, `role` (`officer`, `administrator`), `last_name`, `display_name`, `officer_number` (officers only), `email`, `password_hash`, `temporary_until`, `totp_secret`, `totp_last_step`, `disabled_at`, `created_at`. Officer number and email are each unique, ignoring case, including disabled accounts |
| `sessions` | `id`, `account_id`, `token_hash` (unique), `started_at`, `last_seen_at`, `ended_at`, `ended_reason` (`signed_off`, `replaced`, `reset`, `disabled`, `expired`). A partial unique index allows one open session per officer |
| `challenges` | `id`, `account_id`, `token_hash`, `expires_at`, `wrong_codes`, `pending_totp_secret` |
| `readiness` | `session_id`, `setup` (jsonb), `app_version`, `heard_at` |
| `failures` | `key_hash`, `at` |
| `audit` | `id`, `at`, `actor`, `action`, `subject`, `detail` (jsonb). A trigger refuses update and delete |
| `settings` | one row: `min_app_version`, `recovery_name`, `recovery_contact` |

- [ ] **Step 1: Write the failing tests** in `clients.test.ts`:

```ts
test('each client has its own schema', async () => {
  const a = await createClient(db, { code: 'ALPHA', name: 'Alpha', timeZone: 'Australia/Brisbane' });
  const b = await createClient(db, { code: 'BRAVO', name: 'Bravo', timeZone: 'Australia/Brisbane' });
  await addAccount(await db.forClient(a.id), { number: '100' });
  const { rows } = await (await db.forClient(b.id)).pool.query('select count(*)::int as n from accounts');
  expect(rows[0].n).toBe(0);
});
test('the code is matched without regard to case', async () => expect((await findClientByCode(db, 'alpha'))?.client.code).toBe('ALPHA'));
test('two servers starting together both succeed', async () => { await Promise.all([openDatabase(url), openDatabase(url)]); });
test('audit rows cannot be changed', async () => { await expect(alpha.pool.query("update audit set action = 'x'")).rejects.toThrow(/read-only/); });
test('health needs the database', async () => { expect((await app.inject('/api/health')).statusCode).toBe(200); });
```

- [ ] **Step 2: Run** `cd server && npx vitest run`. Expected: FAIL, modules not found. (Start PostgreSQL with `pg_ctlcluster 16 main start`.)
- [ ] **Step 3: Implement.** `package.json` scripts: `start` is `node src/main.ts`, `check` is `tsc --noEmit`, `test` is `vitest run`. `tsconfig` sets `strict` and `erasableSyntaxOnly`. Migrations run in name order under one advisory lock and are recorded in `schema_migrations`. Fastify's request logging is off; log only method, route pattern, status and duration. `/api/health` returns 503 when a one-second query fails. `main.ts` stops cleanly on `SIGTERM`.
- [ ] **Step 4: Run** `npx vitest run && npm run check`. Expected: PASS.
- [ ] **Step 5: Add CI** for `server/**` with a `postgres:16` service: `npm ci`, check, test. Commit `Add the server with a separate schema for each client`.

### Task 2: Officer sign-on

**Files:**
- Create: `server/src/{passwords,tokens,limits,officers}.ts`, `server/src/routes/officer.ts`
- Test: `server/test/{passwords,officer}.test.ts`

**Interfaces:**
- Produces:
  - `hashPassword(p): Promise<string>`, `verifyOrBurn(p, stored?): Promise<boolean>`, `passwordProblem(p): string | null`, `temporaryPassword(): string`: the rules and stored format of PlateWatch's `server/passwords.ts`
  - `issueToken(clientId): { token, hash }`, `clientIdOf(token): string | null`. A token is `<client id as 32 hex>.<32 random bytes, base64url>`; only its SHA-256 is stored
  - `requireOfficer(req): Promise<{ db: ClientDb; sessionId: string; officer: Officer }>`
  - `interface Officer { id: string; lastName: string; number: string }`
  - `endSession(db, sessionId, reason)`: used by Tasks 4 and 5
- HTTP:

| Request | Result |
|---|---|
| `POST /api/officer/sign-on` `{ code, login, password, newPassword?, appVersion }` | 200 `{ token, officer, clientName, minAppVersion }` |
| | 401 `{ error: 'wrong_details' }`: same reply and same work for a wrong code, login or password, and for a disabled or administrator account |
| | 409 `{ error: 'new_password_needed' }` when the password is temporary and `newPassword` is missing |
| | 400 `{ error: 'password_rule', message }` |
| | 429 `{ error: 'too_many_tries', retryAfterSeconds }` |
| `POST /api/officer/sign-off` | 204, also when already signed off |
| `POST /api/officer/password` `{ password, newPassword }` | 204; the session stays |
| Any officer request with an ended session | 401 `{ error: 'signed_off', reason, at }` |

- [ ] **Step 1: Write the failing tests:**

```ts
test('signs on by number or email', async () => { for (const login of ['4821', 'smith@example.gov.au', 'SMITH@example.gov.au']) expect((await signOn({ login })).statusCode).toBe(200); });
test('wrong code, login and password look the same', async () => { /* the three replies: status 401 and equal bodies */ });
test('a temporary password must be replaced', async () => {
  expect((await signOn({ password: temp })).json().error).toBe('new_password_needed');
  expect((await signOn({ password: temp, newPassword: 'four plain words here' })).statusCode).toBe(200);
  expect((await signOn({ password: temp })).statusCode).toBe(401);
});
test('a temporary password stops working after 72 hours', async () => { /* temporary_until in the past gives 401 */ });
test('the second phone replaces the first', async () => {
  const first = token(await signOn({})), second = token(await signOn({}));
  expect((await whoAmI(first)).json()).toMatchObject({ error: 'signed_off', reason: 'replaced' });
  expect((await whoAmI(second)).statusCode).toBe(200);
});
test('two sign-ons at once leave one open session', async () => { await Promise.all([signOn({}), signOn({})]); expect(await openSessions('4821')).toBe(1); });
test('40 officers can sign on together', async () => { const r = await Promise.all(forty.map(signOnAs)); expect(r.every(x => x.statusCode === 200)).toBe(true); });
test('the eleventh wrong try is refused, and another address still works', async () => { /* 10 x 401, then 429; a different IP gets 200 */ });
test('a token from one client is useless in another', async () => { /* swap the client part: 401 */ });
test('a client under review can still sign on', async () => { /* status review: 200 */ });
```

(`whoAmI` is `GET /api/officer/me`, which returns `{ officer, clientName, minAppVersion }`.)

- [ ] **Step 2: Run** `npx vitest run test/passwords.test.ts test/officer.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement.** Password checks run two at a time and **queue** up to 200 more, unlike PlateWatch, which refuses. Limits count failures over 15 minutes in the `failures` table: 10 for one login from one address, 100 for one address. No limit applies to a login from every address, because that would let a stranger lock an officer out. Replacing a session locks the account row, ends the old session and inserts the new one in one transaction. Take the address from `req.ip` with `trustProxy` set to the load balancer's network range (Fastify ignores a hop count).
- [ ] **Step 4: Run the tests again.** Expected: PASS. Commit `Let officers sign on, with one phone each`.

### Task 3: Administrator sign-in with a second factor

**Files:**
- Create: `server/src/{totp,administrators}.ts`, `server/src/routes/adminSession.ts`
- Test: `server/test/{totp,adminSession}.test.ts`

**Interfaces:**
- Consumes: `verifyOrBurn`, `issueToken`, the limits from Task 2.
- Produces:
  - `totpCode(secret: Buffer, step: number): string`, `matchTotp(secret, code, now, lastStep): number | null` (returns the step used)
  - `seal(plain: Buffer): string`, `open(sealed: string): Buffer`: AES-256-GCM with `DURESS_SECRET_KEY`
  - `requireAdministrator(req): Promise<{ db: ClientDb; admin: { id; name } }>`
- HTTP: `POST /api/admin/sign-in` `{ code, email, password }` gives `{ challenge, next: 'password' | 'enrol' | 'code' }`. `POST /api/admin/new-password` `{ challenge, newPassword }` and `POST /api/admin/enrol` `{ challenge }` (gives `{ otpauthUri }`) move it on. `POST /api/admin/verify` `{ challenge, totp }` sets the cookie. `POST /api/admin/sign-out`. `GET /api/admin/me`.

- [ ] **Step 1: Write the failing tests:** the RFC 6238 SHA-1 vectors, cut to 6 digits (time 59 gives `287082`, 1111111109 gives `081804`, 2000000000 gives `279037`); a code one step early or late works and two steps does not; a used code is refused a second time; the fifth wrong code ends the challenge; a challenge ends after 5 minutes; no cookie is set before the code is right; `next` goes `password`, `enrol`, then done for a new administrator; an officer account gets the same 401 as a wrong password; an idle session ends after 30 minutes and any session after 12 hours; a `POST` with a foreign `Origin` gets 403; the stored secret is not readable without the key.
- [ ] **Step 2: Run** `npx vitest run test/totp.test.ts test/adminSession.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement** with `node:crypto` only. The cookie is `__Host-duress`, `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/`. Every `/api/admin` request other than `GET` needs an `Origin` equal to `config.publicUrl`.
- [ ] **Step 4: Run again.** Expected: PASS. Commit `Add administrator sign-in with a second factor`.

### Task 4: Managing officers and administrators

**Files:**
- Create: `server/src/audit.ts`, `server/src/routes/adminAccounts.ts`; Modify: `server/src/{officers,administrators}.ts`
- Test: `server/test/adminAccounts.test.ts`

**Interfaces:**
- Consumes: `requireAdministrator`, `endSession`, `temporaryPassword`.
- Produces: `record(tx, { actor, action, subject, detail })`, always in the same transaction as the change.
- HTTP, all under `/api/admin`:

| Request | Result |
|---|---|
| `POST /accounts` `{ role, lastName, displayName?, number?, email }` | 201 `{ id, temporaryPassword }` |
| `PATCH /accounts/:id` `{ lastName?, number?, email?, disabled? }` | 204 |
| `POST /accounts/:id/reset-password` | 200 `{ temporaryPassword }`; ends the session |
| `POST /accounts/:id/reset-authenticator` | 204; administrators only, never your own |
| `GET /administrators`, `GET /settings`, `PUT /settings` `{ minAppVersion?, recoveryName?, recoveryContact? }` | Data for F8 |

- [ ] **Step 1: Write the failing tests:** an officer number used in another case or by a disabled account gives 409 `number_taken` (email: `email_taken`); numbers match `^[A-Z0-9-]{1,12}$`; the temporary password appears in the reply and never in `audit`; reset and disable end the officer's session with reasons `reset` and `disabled`; the last working administrator cannot be disabled (409 `last_administrator`); an administrator cannot reset their own authenticator, and a second one can; a client under review gets 403 `under_review` for a new account, while reset and disable still work; an id from another client gives 404; `minAppVersion` must look like `1.0.0`; every change writes one audit row naming the administrator.
- [ ] **Step 2: Run** `npx vitest run test/adminAccounts.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement.** Lock the administrator rows before counting them, so two administrators cannot disable each other at once.
- [ ] **Step 4: Run again.** Expected: PASS. Commit `Let administrators manage accounts`.

### Task 5: Live connection and readiness

**Files:**
- Create: `server/src/{live,readiness}.ts`, `server/src/routes/adminPhones.ts`
- Test: `server/test/{live,readiness}.test.ts`

**Interfaces:**
- Consumes: `requireOfficer`, `endSession`.
- Produces:
  - `SETUP_KEYS = ['overlay', 'notifications', 'fullScreen', 'location', 'exactAlarm', 'doNotDisturb', 'battery', 'installUpdates'] as const`
  - `phoneStatus(input: { disabled; openSession; heardAt; setup; appVersion; minAppVersion; now }): { status: 'disabled' | 'signed_off' | 'not_heard' | 'not_ready' | 'ready'; problems: string[] }`
  - WebSocket `GET /api/officer/live`, authorised by `Authorization: Bearer`. Phone sends `{ type: 'readiness', setup, appVersion }`. Server sends `{ type: 'hello', minAppVersion }`, `{ type: 'heard', at }`, `{ type: 'settings', minAppVersion }`, `{ type: 'signed_off', reason, at }` and then closes with 4001
  - `GET /api/admin/phones?search=&page=`: `{ counts, total, rows: [{ id, lastName, number, status, problems, heardAt, appVersion }] }`, 25 a page, problems first

Status rules, first match wins: disabled; no open session; not heard for more than 5 minutes; any setup item off or missing, or an app older than the minimum; otherwise ready.

- [ ] **Step 1: Write the failing tests** with `app.injectWS`: one `phoneStatus` test per rule, including exactly 5 minutes (still heard) and `1.10.0` counted as newer than `1.9.0`; a readiness message changes the administrator's list; turning one item off later changes it back to `not_ready` with that item in `problems`; a bad or 4 KB+ message is refused and closes the socket with 1008; replacing the session sends `signed_off` with `replaced` to the first phone **when it is connected to a different server copy** (two `buildApp` instances on one database); reconnecting with a live token works after `app.close()` and a new app; a dead socket is dropped after two missed pings, 30 seconds apart; the list reply contains no email.
- [ ] **Step 2: Run** `npx vitest run test/live.test.ts test/readiness.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement** with `@fastify/websocket`, checking the token in `preValidation`. Use one `LISTEN duress` connection per server copy that reconnects with a delay. A notice carries only client id, kind and session id. After the listener reconnects, re-check every open socket's session, because notices sent during the gap are lost.
- [ ] **Step 4: Run again.** Expected: PASS. Commit `Track which phones are ready over a live connection`.

### Task 6: CivicMAPS commands

**Files:**
- Create: `server/src/cli.ts`, `server/README.md`; Test: `server/test/cli.test.ts`

**Interfaces:**
- Produces: `node src/cli.ts <command>`:

| Command | Does |
|---|---|
| `make-password` | Prints a temporary password and its hash. Needs no database, so run it on your own computer |
| `create-client --code --name --time-zone --admin-email --admin-name --admin-hash` | Creates the client and its first administrator |
| `reset-administrator --code --email --hash` | New temporary password, and the authenticator is set up again. For a client with no working administrator |
| `set-client --code [--status active\|review] [--platewatch on\|off]` | Service status and licence |
| `list-clients` | Codes and status only |

- [ ] **Step 1: Write the failing tests:** `create-client` then sign-in with the password from `make-password` gives `next: 'password'`; an existing code fails and changes nothing; `reset-administrator` ends that administrator's sessions and is audited as `CivicMAPS`; no command prints a password except `make-password`.
- [ ] **Step 2: Run** `npx vitest run test/cli.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement** with `node:util` `parseArgs`. The README explains why hashes are passed: output from a task in AWS is kept in its logs. It also says to confirm the request with the client's recovery contact before `reset-administrator`.
- [ ] **Step 4: Run again.** Expected: PASS. Commit `Add the commands CivicMAPS uses to set up a client`.

### Task 7: Administrator page

**Files:**
- Create: `server/admin/{index.html,vite.config.ts,src/{main,api,SignIn,Shell,Officers,AddOfficer,Officer,Settings,ui}.tsx,src/admin.css}`; Modify: `server/src/app.ts` (serve `dist-admin` at `/`), `.github/workflows/server.yml`
- Test: `server/test/admin.spec.ts` (Playwright against a real server and database)

**Interfaces:**
- Consumes: every `/api/admin` route above.
- Produces: screens F1 to F5 and F8. Alarms and Records join the menu in the next plan.

- [ ] **Step 1: Write the failing browser tests:** a new administrator goes through password, authenticator and code to the officers list; adding an officer shows the temporary password once, and it is gone after leaving the page; a phone that connects appears as `READY` within 10 seconds without reloading; search and paging work with 60 officers; reset and disable ask for confirmation first; an ended session returns to sign-in with "You were signed out"; losing the server shows "Not updating since 14:36" rather than old data as current; with fewer than two administrators or no recovery contact, a notice asks for them; raising the minimum version says how many phones it would make not ready; the PlateWatch switch is locked and says why.
- [ ] **Step 2: Run** `npx playwright test --trace off`. Expected: FAIL.
- [ ] **Step 3: Implement** in React, importing `docs/design/civicmaps-tokens.css` and its fonts. Draw the QR code in the browser with `qrcode`, so the secret goes nowhere else. Refresh the list every 5 seconds while the page is visible. Send a Content-Security-Policy of `default-src 'self'; frame-ancestors 'none'`, plus `data:` for images and inline style attributes only if a test shows they are needed.
- [ ] **Step 4: Run again,** and compare 1440×900 screenshots with F1 to F5 and F8. Check keyboard use, visible focus and WCAG AA with `@axe-core/playwright`. Expected: PASS with no violations. Commit `Add the administrator page`.

### Task 8: AWS stack, not deployed

**Files:**
- Create: `server/Dockerfile`, `deploy/aws/{package.json,cdk.json,bin/duress.ts,lib/stack.ts,test/stack.test.ts,README.md}`

**Interfaces:**
- Produces: `DuressStack` with required context `domainName`, `hostedZoneId`, `alarmEmail` and `environment` (`test` or `live`).

- [ ] **Step 1: Write the failing template tests:** `DesiredCount` 2 and minimum healthy 100%; database `MultiAZ` true, encrypted, not public, deletion protection on, 7 days of backups; secrets come from Secrets Manager, never plain environment values; the load balancer idle timeout is 120 seconds (longer than the 30-second ping); HTTPS only; database access only from the service; alarms for no healthy server, fewer than two servers, server errors, database storage and CPU; every resource is tagged with its environment.
- [ ] **Step 2: Run** `cd deploy/aws && npx vitest run`. Expected: FAIL.
- [ ] **Step 3: Implement** from PlateWatch's `deploy/aws/lib/stacks.ts` with its own VPC, cluster, database and secrets. The image uses `node:26-slim`, runs as a user that is not root, and includes the RDS certificate bundle.
- [ ] **Step 4: Run** the tests, then `docker build -f server/Dockerfile .` in CI. Expected: PASS. The README lists the monthly price per resource from the AWS price list, for one shared stack and for one stack per client.
- [ ] **Step 5: Commit** `Describe the AWS stack`. **Do not deploy: that needs the owner's word and AWS access.**

### Task 9: Android app and design system

**Files:**
- Create: `android/` Gradle project with flavours `drill` (`com.civicmaps.duress.test`, name "Duress TEST") and `live` (`com.civicmaps.duress`); `ui/{Tokens,Theme,Components,Icons}.kt`; `res/font/`; `.github/workflows/android.yml`
- Test: `ui/{TokensTest,ComponentsTest}.kt`

**Interfaces:**
- Produces: `DuressTheme { }`, `Civic.colors`, `Civic.type`, and composables `AppHeader`, `PrimaryButton`, `SecondaryButton`, `InfoCard`, `SettingRow`, `StatusBadge(kind, icon, text)`, `Notice(kind, title, body)`, `CodeField`, `PasswordField`, `BottomSheet`. `StatusKind` is `Ok`, `Warning`, `Neutral`, `Info` or `Alarm`.

- [ ] **Step 1: Write the failing tests:** `TokensTest` reads `docs/design/civicmaps-tokens.css` and checks that every colour in `Tokens.kt` equals the token it names; `ComponentsTest` checks that buttons are at least 44 dp high, that each `StatusBadge` has text, and that at 200% font size no button text is cut off.
- [ ] **Step 2: Run** `cd android && ./gradlew testDrillDebugUnitTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Compose tests run on Robolectric with `@Config(sdk = [36])`. Copy the repositories block from `trial/settings.gradle.kts` (Google's mirror first). Icons are the Lucide paths in `docs/design/icons.js`, as vector drawables. `drill` shows a "TEST COPY" strip under the status bar on every screen. Set `allowBackup="false"` and allow HTTPS only.
- [ ] **Step 4: Run** `./gradlew testDrillDebugUnitTest lintDrillDebug assembleDrillDebug`. Expected: PASS. CI also fails if the merged manifest declares a permission Play Protect blocks (reuse the check in `trial/build-trial.sh`). Commit `Start the Android app with the CivicMAPS design system`.

### Task 10: Sign on and guided setup

**Files:**
- Create: `session/{Api,SessionStore,SignOnModel,SignOnScreens}.kt`, `setup/{SetupItem,SetupChecks,SetupModel,SetupScreens}.kt`
- Test: matching `*Test.kt` files, with MockWebServer for `Api`

**Interfaces:**
- Consumes: Task 2 HTTP, Task 5 `SETUP_KEYS`, Task 9 components.
- Produces:
  - `sealed interface SignOnResult { Ok(session); WrongDetails; NewPasswordNeeded; PasswordRule(message); TooManyTries(seconds); NoConnection; ServerProblem }`
  - `data class Session(token, lastName, number, clientName, code)`; `SessionStore.current: StateFlow<Session?>`, `save`, `clear(reason: EndReason?)`
  - `enum class SetupItem(val key: String)` with the eight server keys; `SetupChecks.read(context): Map<SetupItem, Boolean>`

- [ ] **Step 1: Write the failing tests:** each HTTP reply maps to its `SignOnResult`; a timeout gives `NoConnection` and keeps the typed login; two quick taps send one request; the token is not readable in the stored file; a damaged store or a lost Keystore key leads to sign-on, not a crash; the enum keys equal the server's `SETUP_KEYS` (read from `readiness.ts`); setup opens at the first unfinished item and moves on when a check passes on return; "Do this later" skips one item and leaves it off; precise location is asked for before "Allow all the time"; approximate-only location counts as off; outside the personal profile, the app says so and stops before sign-on.
- [ ] **Step 2: Run** the unit tests. Expected: FAIL.
- [ ] **Step 3: Implement** screens A1 to A5. Encrypt the token with an AES-GCM key held in Android Keystore. Take the checks and settings pages from the trial's `SetupItems.kt`. The battery step also explains Samsung's "Never auto sleeping apps", which Android cannot check. If a settings switch is greyed out, the step explains "Allow restricted settings". Never write a request body or token to the log.
- [ ] **Step 4: Run again,** and compare Roborazzi images of A1 to A5 with the drawings. Expected: PASS. Commit `Add sign on and guided setup`.

### Task 11: Stay connected, home and settings

**Files:**
- Create: `live/{LiveClient,LiveService,Backoff,StartReceiver,Recheck}.kt`, `ui/{HomeState,HomeScreen,SettingsScreen}.kt`
- Test: matching `*Test.kt` files

**Interfaces:**
- Consumes: Task 5 WebSocket messages, `SessionStore`, `SetupChecks`.
- Produces:
  - `sealed interface HomeState { SignedOff(reason: EndReason?, at); NotReady(problems: List<Problem>); SetupComplete }`
  - `homeState(session, setup, connection, minAppVersion, appVersion): HomeState`
  - `LiveClient.state: StateFlow<Connection>` (`Live(heardAt)`, `Reconnecting(since)`); the next plan adds alarm messages to it

- [ ] **Step 1: Write the failing tests:** retry delays are 1, 2, 4, 8, 16 and then 30 seconds with up to 20% added, and return to 1 after a good connection; a network coming back retries at once; 401 `signed_off` stops retrying and shows the reason, and any other failure keeps the session; readiness is sent on connection, on any change and every 2 minutes; no reply for 45 seconds counts as reconnecting; 60 seconds of reconnecting makes the phone `NotReady` with "No connection"; an old version makes it `NotReady`; `homeState` never returns a state that says alarms work; the 12-hour reminder repeats every 12 hours and never signs off.
- [ ] **Step 2: Run** the unit tests. Expected: FAIL.
- [ ] **Step 3: Implement** screens B1 to B6 and E1. B1 reads **Setup complete**, in blue, with "Alarms are not built yet in this copy. Keep using your radio." Settings leaves out the siren test and SOS position until they exist. `LiveService` is a `specialUse` foreground service. It is restored by exact alarms, `BOOT_COMPLETED` and opening the app, as in the trial's `UpdateWatch` and `TrialService`. The background check runs every 15 minutes and notifies once per new problem. A replaced phone sounds the normal notification tone and vibrates.
- [ ] **Step 4: Run** `./gradlew testDrillDebugUnitTest lintDrillDebug assembleDrillDebug` and compare images with the drawings. Expected: PASS. Commit `Keep the phone connected and show whether it is ready`.

### Task 12: Prove it end to end

**Files:**
- Create: `docs/testing/accounts-and-readiness.md`; Modify: `docs/plans/HANDOFF.md`, `docs/plans/NEXT-SESSION-PROMPT.md`

- [ ] **Step 1:** Run the app's real `Api` and `LiveClient` on the JVM against a real local server: create a client, sign on, change the password, connect, report setup, sign on again elsewhere, and see `replaced`. Add it to CI as `./gradlew :app:testDrillDebugUnitTest --tests '*EndToEnd*'` with the server started first. Expected: PASS.
- [ ] **Step 2:** Write the phone test for the owner: install, sign on, all eight steps, then turn each permission off and check that the phone and administrator page notice; aeroplane mode; restart; overnight idle; a second phone. This needs the test server, so it waits for AWS access.
- [ ] **Step 3:** Update the handoff files, commit and push. Fix every CI and Codex finding.

## Not in this plan

Raising, receiving and records (step 3), maps and location (step 4), app updates and the release signing key (step 5), the PlateWatch link (step 6) and push messages (step 3). Until step 5, test copies built by CI have different keys, so the old copy must be uninstalled first.
