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

## Deploy

Needs an AWS sign-in for the right account, Docker, a Route 53 zone that covers the domain, and `npx cdk bootstrap` run once per account and region.

```bash
npx cdk diff   -c environment=test -c domainName=… -c hostedZoneId=… -c alarmEmail=…
npx cdk deploy -c environment=test -c domainName=… -c hostedZoneId=… -c alarmEmail=…
```

Then confirm the email AWS sends, or alarms go nowhere. `RunCommand` in the output runs the commands in `server/README.md`. Never run `make-password` there: its output would be kept in the log.

## Monthly cost

Sydney, from the AWS public price list on 31/12/2026, in US dollars before GST, for a 730-hour month.

| Resource | Price | Test | Live |
|---|---|---|---|
| Servers, 0.5 vCPU each | 0.04856 per vCPU-hour | 17.72 | 35.45 |
| Servers, 1 GB memory each | 0.00532 per GB-hour | 3.88 | 7.77 |
| Database `db.t4g.micro` | 0.025 per hour, or 0.051 with standby | 18.25 | 37.23 |
| Database storage, 20 GB | 0.138 per GB, or 0.276 with standby | 2.76 | 5.52 |
| Load balancer | 0.0252 per hour | 18.40 | 18.40 |
| Load balancer use, 1 unit at most for a small client | 0.008 per hour | 5.84 | 5.84 |
| Public addresses: 2 load balancer, and 1 per server | 0.005 per hour each | 10.95 | 14.60 |
| Secrets: 2 | 0.40 each | 0.80 | 0.80 |
| Alarms: 4 or 5 | 0.10 each | 0.40 | 0.50 |
| **Total** | | **about 79** | **about 126** |

Logs (0.67 per GB) and data sent out are extra, and small at this size.

- **One shared live stack:** about 126 a month however many clients use it. Each client has its own schema. Past about four busy clients, use a larger database: each server may open up to 8 connections per client.
- **One live stack per client:** about 126 a month for each client, with nothing shared.
