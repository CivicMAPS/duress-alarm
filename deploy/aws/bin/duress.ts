import * as cdk from 'aws-cdk-lib';
import { DuressStack } from '../lib/stack.ts';

const app = new cdk.App();
const need = (name: string): string => {
  const value = app.node.tryGetContext(name) as unknown;
  if (typeof value !== 'string' || !value) throw new Error(`Set ${name} with -c ${name}=… (deploy/aws/README.md).`);
  return value;
};
const environment = need('environment');
// Both may be left empty: linking from CivicMAPS Platform is then off.
const plateWatchUrl = (app.node.tryGetContext('plateWatchUrl') as string | undefined)?.trim();
const platformKeySha256 = (app.node.tryGetContext('platformKeySha256') as string | undefined)?.trim();
if (plateWatchUrl && !/^https:\/\/[a-z0-9.-]+$/.test(plateWatchUrl)) throw new Error('plateWatchUrl must be https:// and a host name, with nothing after it.');
if (platformKeySha256 && !/^[0-9a-f]{64}$/.test(platformKeySha256)) throw new Error('platformKeySha256 must be 64 lower-case hexadecimal digits. Never enter the key itself.');
if (environment !== 'test' && environment !== 'live') throw new Error('environment must be test or live.');

new DuressStack(app, `Duress-${environment}`, {
  env: { account: process.env.CDK_DEFAULT_ACCOUNT, region: (app.node.tryGetContext('region') as string | undefined) ?? 'ap-southeast-2' },
  description: `CivicMAPS Duress Alarm (${environment})`,
  environment,
  domainName: need('domainName'),
  hostedZoneId: need('hostedZoneId'),
  alarmEmail: need('alarmEmail'),
  ...(plateWatchUrl ? { plateWatchUrl } : {}),
  ...(platformKeySha256 ? { platformKeySha256 } : {}),
});
