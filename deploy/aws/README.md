# Duress Alarm on AWS

**Not deployed.** Deploying needs the owner's word and AWS access.

One stack holds one environment: its own network, servers behind an HTTPS load balancer, a PostgreSQL database and email alarms.

| | Test | Live |
|---|---|---|
| Servers | 1 | 2, in separate zones |
| Standby database in a second zone | No | Yes |
| Size, backups, encryption and update process | Same | Same |

Live never runs without its spares: a missed alarm costs more than they do (owner, 31/12/2026). The test version stops while a failed server or database recovers, so **never use it for real duty**. It also cannot show a switch to the standby: rehearse that on live before any officer relies on it.

Nothing is shared with PlateWatch.

## Check it

```bash
npm ci && npm run check && npm test
```

## Set up, once

GitHub deploys with temporary permission from AWS, so no AWS key is stored or shared. Only the `main` branch of this repository may do it, and only when a person starts it.

**1. In AWS.** Sign in to the account PlateWatch uses, choose the Sydney region, and open CloudShell (the `>_` icon at the top). It already has the AWS tools. Paste:

```bash
git clone --depth 1 https://github.com/CivicMAPS/duress-alarm.git && bash duress-alarm/deploy/aws/setup.sh
```

It shows the account and asks before changing anything. It makes the permission (`setup.yaml`) and CDK's own roles and storage, kept apart from PlateWatch's. At the end it prints two values for step 2.

On a phone, CloudShell reconnects when you switch apps, which stops the script. This keeps it going, and `cat setup.log` shows the result:

```bash
echo yes | nohup bash duress-alarm/deploy/aws/setup.sh > setup.log 2>&1 &
```

**2. In GitHub.** In this repository: Settings, Secrets and variables, Actions.

| Tab | Name | Value |
|---|---|---|
| Secrets | `AWS_DEPLOY_ROLE` | Printed by step 1 |
| Secrets | `HOSTED_ZONE_ID` | Printed by step 1, beside the domain |
| Secrets | `ALARM_EMAIL` | Who is emailed when the server is at risk |
| Variables | `TEST_DOMAIN` | The web address, without `https://`. It must be inside the domain above |
| Variables | `PLATEWATCH_URL`, `PLATFORM_KEY_SHA256` | Later, for [linking from CivicMAPS Platform](#linking-from-civicmaps-platform) |

**What this allows.** Whoever can change `main` and start the workflow can change this AWS account, because deploying makes networks, databases and roles. `setup.yaml` refuses changes to anything marked as PlateWatch's. That guards against mistakes, not against someone determined. Before live, use a separate AWS account for it, and require a review on `main`.

## Deploy the test server

GitHub, Actions, Deploy, Run workflow, on `main`. First choose **Show what would change**, then **Deploy**. Charges start with the first Deploy.

Then confirm the email AWS sends, or alarms go nowhere. Set up each client by running `new-client.sh` in CloudShell. `RunCommand` in the output runs the other commands in `server/README.md`. Never run `make-password` there: its output would be kept in the log.

## The Google key for routes

Optional. Without it phones show the distance in a straight line, and no arrival time. Use a key apart from the map's, because this one is never in an app.

1. In Google Cloud, switch on **Routes API** and make an API key. Limit it to Routes API.
2. Under Quotas for Routes API, set a daily limit for computing routes, such as 1,000. Five responders in a 15-minute alarm use about 150, and up to twice that within 1 km.
3. In the AWS console, region Sydney: Secrets Manager, the secret described as "the Google key for routes", Retrieve secret value, Edit, Plaintext. Replace `not-set` with the key. Nothing else, no quotes.
4. The server reads it when it starts: ECS, the cluster, the service, Update, tick **Force new deployment**, Update.

If the server log says `error routes 400` or `error routes 403`, the key or its limits are wrong. `routes paused for a minute` follows ten failures in a row.

To switch routes off, put `not-set` back and repeat step 4. **Never delete the secret:** the server cannot start without it, and alarms need the server.

Going back to a server older than 0.4.0 leaves the table `routes` unattended. Run `truncate routes` in each client's schema.

## Linking from CivicMAPS Platform

Optional. Until it is set up, links are made and removed with the commands in `server/README.md`. Alarms need none of it.

1. Deploy PlateWatch first, then this server.
2. **Set-up key, for PlateWatch.** AWS has already made it. In CloudShell, run the command that the Deploy log shows as `SetupKeyHashCommand`. It shows the key's hash. Give the hash to the PlateWatch server, as its own guide says.
3. **Platform key.** The Platform server makes it and shows its hash. Put the hash, never the key, in the GitHub variable `PLATFORM_KEY_SHA256`.
4. Put PlateWatch's address in the GitHub variable `PLATEWATCH_URL`, such as `https://platewatch.example.com`.
5. Run Deploy again.

To switch it off, empty `PLATFORM_KEY_SHA256` and deploy. Links stay as they are. An unlink already asked for still finishes.

## Monthly cost

Sydney, from the AWS public price list on 31/12/2026, in US dollars before GST, for a 730-hour month.

| Resource | Price | Test | Live |
|---|---|---|---|
| Servers, 0.5 vCPU each (ARM) | 0.03885 per vCPU-hour | 14.18 | 28.36 |
| Servers, 1 GB memory each (ARM) | 0.00426 per GB-hour | 3.11 | 6.22 |
| Database `db.t4g.micro` | 0.025 per hour, or 0.051 with standby | 18.25 | 37.23 |
| Database storage, 20 GB | 0.138 per GB, or 0.276 with standby | 2.76 | 5.52 |
| Load balancer | 0.0252 per hour | 18.40 | 18.40 |
| Load balancer use, 1 unit at most for a small client | 0.008 per hour | 5.84 | 5.84 |
| Public addresses: 2 load balancer, and 1 per server | 0.005 per hour each | 10.95 | 14.60 |
| Secrets: 4 | 0.40 each | 1.60 | 1.60 |
| Alarms: 4 or 5 | 0.10 each | 0.40 | 0.50 |
| **Total** | | **about 75** | **about 117** |

Why each part is there:

| Part | Without it |
|---|---|
| Server size | Half the size took 22 to 23 seconds to sign on 100 officers at once. The app gives up at 20. This size took 10 to 11 (measured 31/12/2026, now checked by `server/test/shift.ts` on every change) |
| Second server (live) | No alarms while a failed server is replaced |
| Standby database (live) | No alarms while a failed database is repaired or restored |
| Load balancer | No way to move phones to the other server, or to update without a break |
| Database size and storage | Already the smallest that AWS offers of this type |

Logs (0.67 per GB) and data sent out are extra, and small at this size.

- **One shared live stack:** about 117 a month however many clients use it. Each client has its own schema. Past about four busy clients, use a larger database: each server may open up to 8 connections per client.
- **One live stack per client:** about 117 a month for each client, with nothing shared.
