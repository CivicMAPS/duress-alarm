# Duress Alarm server

Officer sign-on, phone readiness and the administrator page. Node 22.18 or later runs the TypeScript directly, so only the administrator page is built (`npm run build`).

## Run the checks

```bash
pg_ctlcluster 16 main start   # any PostgreSQL 16 will do
npm ci
npm run check && npm test
npm run test:page             # builds the administrator page and tests it in a browser
```

Tests use `DURESS_TEST_DATABASE_URL` (default `postgres://duress:duress@localhost:5432/postgres`). The role must be allowed to create databases. Each test file makes its own and drops it.

## Settings

| Variable | Meaning |
|---|---|
| `DURESS_PUBLIC_URL` | Address of the administrator page. Changes from any other site are refused |
| `DURESS_SECRET_KEY` | 64 hexadecimal characters. Seals authenticator secrets: if it is lost, every administrator must set up sign-in again |
| `DURESS_TRUSTED_PROXIES` | The load balancer's network ranges. Without it, sign-in limits treat everyone as one address |
| `DATABASE_URL`, or `PGHOST` and the rest | The database |
| `DURESS_DB_CA_FILE` | Certificate file used to check the database's identity |
| `PORT` | Default 8787 |

## Commands for CivicMAPS

`node src/cli.ts` lists them.

**Set up a client.** Run `make-password` on your own computer, never in AWS: output from an AWS task is kept in its logs. Give the password to the administrator by phone, and pass only the hash to `create-client`. It works for 72 hours. Ask them to add a second administrator and a recovery contact straight away.

**An administrator cannot sign in.** Another administrator can reset them on the page. If there is no other, first confirm the request with the client's recovery contact, using details you already hold. Then use `make-password` and `reset-administrator`.

**Service under review.** `set-client --status review` stops new accounts only. Officers can still sign on, and alarms always work.
