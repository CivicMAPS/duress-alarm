import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import * as cdk from 'aws-cdk-lib';
import { Match, Template } from 'aws-cdk-lib/assertions';
import { expect, test } from 'vitest';
import { DuressStack } from '../lib/stack.ts';

const DOMAIN = 'duress.example.com';
const stack = new DuressStack(new cdk.App(), 'Duress', {
  env: { region: 'ap-southeast-2' }, environment: 'test', domainName: DOMAIN, hostedZoneId: 'Z0EXAMPLE', alarmEmail: 'ops@example.com',
});
const t = Template.fromStack(stack);
const only = (type: string) => Object.values(t.findResources(type)).map((r) => r.Properties);
const container = only('AWS::ECS::TaskDefinition')[0].ContainerDefinitions[0];

test('two servers, and never fewer while updating', () => {
  t.hasResourceProperties('AWS::ECS::Service', {
    DesiredCount: 2,
    DeploymentConfiguration: Match.objectLike({ MinimumHealthyPercent: 100, DeploymentCircuitBreaker: { Enable: true, Rollback: true } }),
  });
});

test('the database has a standby, is private, encrypted, backed up and protected', () => {
  t.hasResource('AWS::RDS::DBInstance', {
    DeletionPolicy: 'Snapshot',
    Properties: Match.objectLike({ Engine: 'postgres', MultiAZ: true, StorageEncrypted: true, PubliclyAccessible: false, DeletionProtection: true, BackupRetentionPeriod: 7 }),
  });
});

test('only the server can reach the database', () => {
  const [database] = only('AWS::RDS::DBInstance');
  const group = database.VPCSecurityGroups[0];
  const rules = only('AWS::EC2::SecurityGroupIngress').filter((r) => JSON.stringify(r.GroupId) === JSON.stringify(group));
  expect(rules).toHaveLength(1);
  expect(JSON.stringify(rules[0].SourceSecurityGroupId)).toContain('ServerService');
  for (const g of only('AWS::EC2::SecurityGroup')) {
    for (const rule of g.SecurityGroupIngress ?? []) expect([80, 443]).toContain(rule.FromPort);
  }
});

test('secrets come from Secrets Manager and never sit in plain settings', () => {
  expect(container.Secrets.map((s: { Name: string }) => s.Name).sort()).toEqual(['DURESS_SECRET_KEY', 'PGDATABASE', 'PGHOST', 'PGPASSWORD', 'PGPORT', 'PGUSER']);
  const plain = Object.fromEntries(container.Environment.map((e: { Name: string; Value: unknown }) => [e.Name, e.Value]));
  expect(plain).toEqual({ PORT: '8787', DURESS_PUBLIC_URL: `https://${DOMAIN}`, DURESS_TRUSTED_PROXIES: '10.0.0.0/16', DURESS_DB_CA_FILE: '/app/rds-ca.pem' });
});

test('the generated key is 64 hexadecimal characters, as the server requires', () => {
  const key = only('AWS::SecretsManager::Secret').map((s) => s.GenerateSecretString).find((g) => g.PasswordLength === 64);
  expect(key).toMatchObject({ ExcludePunctuation: true, ExcludeUppercase: true, ExcludeCharacters: 'ghijklmnopqrstuvwxyz' });
});

test('losing the stack does not lose the key', () => {
  const kept = Object.values(t.findResources('AWS::SecretsManager::Secret')).filter((s) => s.Properties.GenerateSecretString.PasswordLength === 64);
  expect(kept[0]!.DeletionPolicy).toBe('Retain');
});

test('HTTPS only, and quiet live connections stay open', () => {
  t.hasResourceProperties('AWS::ElasticLoadBalancingV2::Listener', { Port: 80, DefaultActions: [Match.objectLike({ Type: 'redirect', RedirectConfig: Match.objectLike({ Protocol: 'HTTPS' }) })] });
  t.hasResourceProperties('AWS::ElasticLoadBalancingV2::Listener', { Port: 443, Protocol: 'HTTPS' });
  t.hasResourceProperties('AWS::ElasticLoadBalancingV2::LoadBalancer', { LoadBalancerAttributes: Match.arrayWith([{ Key: 'idle_timeout.timeout_seconds', Value: '120' }]) });
});

test('a database switching to its standby does not make AWS replace both servers', () => {
  const [g] = only('AWS::ElasticLoadBalancingV2::TargetGroup');
  expect(g.HealthCheckPath).toBe('/api/health');
  expect(g.HealthCheckIntervalSeconds * g.UnhealthyThresholdCount).toBeGreaterThanOrEqual(150);
});

test('someone is emailed when the service is at risk', () => {
  t.hasResourceProperties('AWS::SNS::Subscription', { Protocol: 'email', Endpoint: 'ops@example.com' });
  const alarms = only('AWS::CloudWatch::Alarm');
  expect(alarms.map((a) => a.MetricName ?? a.Metrics[0].MetricStat.Metric.MetricName).sort()).toEqual(['CPUUtilization', 'FreeStorageSpace', 'HTTPCode_Target_5XX_Count', 'HealthyHostCount', 'HealthyHostCount']);
  for (const a of alarms) expect(a.AlarmActions).toHaveLength(1);
  expect(alarms.filter((a) => a.MetricName === 'HealthyHostCount').map((a) => [a.Threshold, a.TreatMissingData]).sort()).toEqual([[1, 'breaching'], [2, 'breaching']]);
});

test('everything is marked with its environment', () => {
  for (const type of ['AWS::RDS::DBInstance', 'AWS::EC2::VPC', 'AWS::ECS::Cluster', 'AWS::SecretsManager::Secret', 'AWS::ElasticLoadBalancingV2::LoadBalancer']) {
    for (const r of only(type)) expect(r.Tags).toEqual(expect.arrayContaining([{ Key: 'Environment', Value: 'test' }, { Key: 'Project', Value: 'DuressAlarm' }]));
  }
});

test('the image does not run as root and checks the database certificate', () => {
  const file = readFileSync(new URL('../../../server/Dockerfile', import.meta.url), 'utf8');
  expect(file.lastIndexOf('USER node')).toBeGreaterThan(file.lastIndexOf('FROM '));
  expect(file).toContain('rds-ca.pem');
});

test('a missing or wrong setting stops before anything is made', () => {
  const run = (context: object) => spawnSync(process.execPath, ['--no-warnings', 'bin/duress.ts'], { cwd: new URL('..', import.meta.url), encoding: 'utf8', env: { PATH: process.env.PATH, CDK_CONTEXT_JSON: JSON.stringify(context) } });
  const good = { domainName: DOMAIN, hostedZoneId: 'Z0EXAMPLE', alarmEmail: 'ops@example.com', environment: 'live' };
  expect(run({ ...good, alarmEmail: undefined }).stderr).toContain('alarmEmail');
  expect(run({ ...good, environment: 'production' }).stderr).toContain('test or live');
  expect(run(good).status).toBe(0);
});
