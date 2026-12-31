# Duress Alarm on AWS

**Not deployed.** Deploying needs the owner's word and AWS access.

One stack holds one environment: its own network, two servers behind an HTTPS load balancer, a PostgreSQL database with a standby in a second zone, and email alarms. Nothing is shared with PlateWatch.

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

| Resource | Price | Monthly |
|---|---|---|
| Servers: 2 × 0.5 vCPU | 0.04856 per vCPU-hour | 35.45 |
| Servers: 2 × 1 GB memory | 0.00532 per GB-hour | 7.77 |
| Database `db.t4g.micro` with standby | 0.051 per hour | 37.23 |
| Database storage, 20 GB with standby | 0.276 per GB | 5.52 |
| Load balancer | 0.0252 per hour | 18.40 |
| Load balancer use, 1 unit at most for a small client | 0.008 per hour | 5.84 |
| Public addresses: 2 servers, 2 load balancer | 0.005 per hour each | 14.60 |
| Secrets: 2 | 0.40 each | 0.80 |
| Alarms: 5 | 0.10 each | 0.50 |
| **Total** | | **about 126** |

Logs (0.67 per GB) and data sent out are extra, and small at this size.

- **One shared stack:** about 126 a month however many clients use it. Each client has its own schema. Past about four busy clients, use a larger database: each server may open up to 8 connections per client.
- **One stack per client:** about 126 a month for each client, with nothing shared.
