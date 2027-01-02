import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import * as cdk from 'aws-cdk-lib';
import { Match, Template } from 'aws-cdk-lib/assertions';
import { expect, test } from 'vitest';
import { DuressStack } from '../lib/stack.ts';

const DOMAIN = 'duress.example.com';
const make = (environment: 'test' | 'live') => Template.fromStack(new DuressStack(new cdk.App(), 'Duress', {
  env: { region: 'ap-southeast-2' }, environment, domainName: DOMAIN, hostedZoneId: 'Z0EXAMPLE', alarmEmail: 'ops@example.com',
}));
const t = make('live');
const lean = make('test');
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

test('the test version has no spares, and otherwise the same size and protection', () => {
  const strip = (from: Template, type: string, spare: string) =>
    Object.values(from.findResources(type)).map((r) => ({ ...r.Properties, [spare]: undefined, Tags: undefined }));
  lean.hasResourceProperties('AWS::ECS::Service', { DesiredCount: 1 });
  lean.hasResourceProperties('AWS::RDS::DBInstance', { MultiAZ: false });
  expect(strip(lean, 'AWS::ECS::Service', 'DesiredCount')).toEqual(strip(t, 'AWS::ECS::Service', 'DesiredCount'));
  expect(strip(lean, 'AWS::RDS::DBInstance', 'MultiAZ')).toEqual(strip(t, 'AWS::RDS::DBInstance', 'MultiAZ'));
  const size = (from: Template) => Object.values(from.findResources('AWS::ECS::TaskDefinition')).map((r) => [r.Properties.Cpu, r.Properties.Memory]);
  expect(size(lean)).toEqual(size(t));
  // One server is normal there, so nobody is emailed about it.
  const alarms = Object.values(lean.findResources('AWS::CloudWatch::Alarm')).map((a) => a.Properties);
  expect(alarms.filter((a) => a.MetricName === 'HealthyHostCount').map((a) => a.Threshold)).toEqual([1]);
  expect(alarms).toHaveLength(4);
});

test('cheaper ARM processors, with an image built for them', () => {
  t.hasResourceProperties('AWS::ECS::TaskDefinition', { RuntimePlatform: { CpuArchitecture: 'ARM64', OperatingSystemFamily: 'LINUX' } });
});

test('deploying uses its own AWS roles, which GitHub may use only from main', () => {
  const settings = JSON.parse(readFileSync(new URL('../cdk.json', import.meta.url), 'utf8'));
  expect(settings.context['@aws-cdk/core:bootstrapQualifier']).toBe('duress');
  const setup = readFileSync(new URL('../setup.yaml', import.meta.url), 'utf8');
  expect(setup.match(/:sub: .*/g)).toEqual([':sub: repo:CivicMAPS@272728341/duress-alarm@1518985242:ref:refs/heads/main']);
  expect(setup).toContain('role/cdk-duress-*');
  expect(readFileSync(new URL('../setup.sh', import.meta.url), 'utf8')).toContain('--qualifier duress ');
});

test('the warning address is in no name, because GitHub shows names in public logs', () => {
  for (const from of [t, lean]) {
    const names = Object.entries(from.toJSON().Resources as Record<string, { Metadata?: unknown }>).map(([id, r]) => id + JSON.stringify(r.Metadata ?? ''));
    expect(names.filter((n) => /ops.?example/i.test(n))).toEqual([]);
  }
});

test('the setup lists public domains', () => {
  // `!Config.PrivateZone` means (!Config).PrivateZone to the AWS tools, and lists nothing.
  expect(readFileSync(new URL('../setup.sh', import.meta.url), 'utf8')).toContain('HostedZones[?Config.PrivateZone==`false`].[Name,Id]');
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
  expect(container.Secrets.map((s: { Name: string }) => s.Name).sort()).toEqual(['DURESS_PLATEWATCH_SETUP_KEY', 'DURESS_ROUTES_KEY', 'DURESS_SECRET_KEY', 'PGDATABASE', 'PGHOST', 'PGPASSWORD', 'PGPORT', 'PGUSER']);
  const plain = Object.fromEntries(container.Environment.map((e: { Name: string; Value: unknown }) => [e.Name, e.Value]));
  expect(plain).toEqual({ PORT: '8787', DURESS_PUBLIC_URL: `https://${DOMAIN}`, DURESS_TRUSTED_PROXIES: '10.0.0.0/16', DURESS_DB_CA_FILE: '/app/rds-ca.pem' });
});

test('the generated key is 64 hexadecimal characters, as the server requires', () => {
  const key = only('AWS::SecretsManager::Secret').map((s) => s.GenerateSecretString).find((g) => g?.PasswordLength === 64);
  expect(key).toMatchObject({ ExcludePunctuation: true, ExcludeUppercase: true, ExcludeCharacters: 'ghijklmnopqrstuvwxyz' });
});

test('the routes key starts as "not-set", which the server takes as none, until the owner enters it', () => {
  const secret = only('AWS::SecretsManager::Secret').filter((s) => s.SecretString);
  expect(secret).toMatchObject([{ SecretString: 'not-set' }]);
  const from = container.Secrets.find((s: { Name: string }) => s.Name === 'DURESS_ROUTES_KEY').ValueFrom.Ref;
  expect(t.findResources('AWS::SecretsManager::Secret')[from]!.Properties.SecretString).toBe('not-set');
});
test('losing the stack does not lose the key', () => {
  const kept = Object.values(t.findResources('AWS::SecretsManager::Secret')).filter((s) => s.Properties.GenerateSecretString?.PasswordLength === 64);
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
    for (const r of only(type)) expect(r.Tags).toEqual(expect.arrayContaining([{ Key: 'Environment', Value: 'live' }, { Key: 'Project', Value: 'DuressAlarm' }]));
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

test('linking from CivicMAPS Platform: settings only when given, and no key outside AWS secrets', () => {
  const env = (from: Template) => Object.values(from.findResources('AWS::ECS::TaskDefinition'))[0]!.Properties.ContainerDefinitions[0];
  const names = (c: { Environment: { Name: string }[] }) => c.Environment.map((e) => e.Name);
  expect(names(env(t))).not.toContain('DURESS_PLATEWATCH_URL');
  expect(names(env(t))).not.toContain('DURESS_PLATFORM_KEY_SHA256');
  expect(env(t).Secrets.map((s: { Name: string }) => s.Name)).toContain('DURESS_PLATEWATCH_SETUP_KEY');
  const set = Template.fromStack(new DuressStack(new cdk.App(), 'Duress', {
    env: { region: 'ap-southeast-2' }, environment: 'test', domainName: DOMAIN, hostedZoneId: 'Z0EXAMPLE', alarmEmail: 'ops@example.com',
    plateWatchUrl: 'https://platewatch.example.com', platformKeySha256: 'a'.repeat(64),
  }));
  expect(env(set).Environment).toEqual(expect.arrayContaining([
    { Name: 'DURESS_PLATEWATCH_URL', Value: 'https://platewatch.example.com' }, { Name: 'DURESS_PLATFORM_KEY_SHA256', Value: 'a'.repeat(64) }]));
  const command = JSON.stringify(Object.values(t.findOutputs('SetupKeyHashCommand'))[0]!.Value);
  expect(command).toMatch(/sha256sum \| cut -c1-64"/);
});
