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
| `DURESS_ROUTES_KEY` | Google key for routes and arrival times. Without it, or as `not-set`, phones show distances in a straight line |
| `DURESS_PLATEWATCH_URL`, `DURESS_PLATEWATCH_SETUP_KEY`, `DURESS_PLATFORM_KEY_SHA256` | Linking from CivicMAPS Platform. Without them, only the commands below do it |
| `DURESS_TRUSTED_PROXIES` | The load balancer's network ranges. Without it, sign-in limits treat everyone as one address |
| `DATABASE_URL`, or `PGHOST` and the rest | The database |
| `DURESS_DB_CA_FILE` | Certificate file used to check the database's identity |
| `PORT` | Default 8787 |

## Commands for CivicMAPS

`node src/cli.ts` lists them.

**Set up a client.** In AWS CloudShell, run `deploy/aws/new-client.sh`. It asks for the details, makes the password in that window and gives AWS only its hash. Give the password to the administrator by phone. It works for 72 hours. Never run `make-password` as an AWS task: its output is kept in the logs. Ask them to add a second administrator and a recovery contact straight away.

**An administrator cannot sign in.** Another administrator can reset them on the page. If there is no other, first confirm the request with the client's recovery contact, using details you already hold. Then use `make-password` and `reset-administrator`.

**Service under review.** `set-client --status review` stops new accounts only. Officers can still sign on, and alarms always work.

**Link a client to PlateWatch.** Normally done in CivicMAPS Platform (`docs/contracts/platewatch-link-control.md`). These steps are the backup. Both servers must have the link deployed, PlateWatch first.

1. In AWS CloudShell, run `deploy/aws/link-platewatch.sh`. It runs `set-client --platewatch on`, then `link-platewatch`, which makes the key, keeps it sealed and prints a command.
2. Run that command on the PlateWatch server. It holds the key's hash, never the key.
3. The client's administrator turns on "Share Code 1 with PlateWatch" in Settings. It stays off if PlateWatch does not answer or does not accept the key.

Officers are matched by officer number, which must be written the same way in both. To replace the key, repeat steps 1 and 2.

**Remove the link when the Platform is down.** `unlink-platewatch --code --reason`. Nothing new is shared from then on. Alarms already shared run to their end, and then the server deletes the key in both products by itself. Run it again to see whether it is done. Duress Alarm carries on alone throughout.
