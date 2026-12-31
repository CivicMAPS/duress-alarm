import * as cdk from 'aws-cdk-lib';
import { DuressStack } from '../lib/stack.ts';

const app = new cdk.App();
const need = (name: string): string => {
  const value = app.node.tryGetContext(name) as unknown;
  if (typeof value !== 'string' || !value) throw new Error(`Set ${name} with -c ${name}=… (deploy/aws/README.md).`);
  return value;
};
const environment = need('environment');
if (environment !== 'test' && environment !== 'live') throw new Error('environment must be test or live.');

new DuressStack(app, `Duress-${environment}`, {
  env: { account: process.env.CDK_DEFAULT_ACCOUNT, region: (app.node.tryGetContext('region') as string | undefined) ?? 'ap-southeast-2' },
  description: `CivicMAPS Duress Alarm (${environment})`,
  environment,
  domainName: need('domainName'),
  hostedZoneId: need('hostedZoneId'),
  alarmEmail: need('alarmEmail'),
});
