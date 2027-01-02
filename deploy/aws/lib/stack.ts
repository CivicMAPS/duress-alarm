/**
 * Duress Alarm on AWS, on its own: nothing is shared with PlateWatch. Follows PlateWatch's
 * deploy/aws/lib/stacks.ts, but with two servers and a standby database, because an alarm must
 * get through while one of either is being replaced. The test version has no spares, to save cost
 * (owner, 31/12/2026). Everything else is the same, so that it tests what live will run.
 */
import { fileURLToPath } from 'node:url';
import * as cdk from 'aws-cdk-lib';
import * as acm from 'aws-cdk-lib/aws-certificatemanager';
import * as cloudwatch from 'aws-cdk-lib/aws-cloudwatch';
import { SnsAction } from 'aws-cdk-lib/aws-cloudwatch-actions';
import * as ec2 from 'aws-cdk-lib/aws-ec2';
import { Platform } from 'aws-cdk-lib/aws-ecr-assets';
import * as ecs from 'aws-cdk-lib/aws-ecs';
import { ApplicationLoadBalancedFargateService } from 'aws-cdk-lib/aws-ecs-patterns';
import * as elb from 'aws-cdk-lib/aws-elasticloadbalancingv2';
import { RetentionDays } from 'aws-cdk-lib/aws-logs';
import * as rds from 'aws-cdk-lib/aws-rds';
import { HostedZone } from 'aws-cdk-lib/aws-route53';
import { Secret } from 'aws-cdk-lib/aws-secretsmanager';
import { Subscription, SubscriptionProtocol, Topic } from 'aws-cdk-lib/aws-sns';
import type { Construct } from 'constructs';

export interface DuressStackProps extends cdk.StackProps {
  environment: 'test' | 'live';
  domainName: string;
  hostedZoneId: string;
  /** Who is told when the service is at risk. */
  alarmEmail: string;
  /** For linking from CivicMAPS Platform: PlateWatch's address, and the SHA-256 of the Platform's key. */
  plateWatchUrl?: string;
  platformKeySha256?: string;
}

const NETWORK = '10.0.0.0/16';
const PORT = 8787;

export class DuressStack extends cdk.Stack {
  constructor(scope: Construct, id: string, props: DuressStackProps) {
    super(scope, id, props);
    const spares = props.environment === 'live';
    cdk.Tags.of(this).add('Project', 'DuressAlarm');
    cdk.Tags.of(this).add('Environment', props.environment);

    // No NAT gateway, to save its cost: servers have public addresses but accept traffic only from
    // the load balancer. The database has no route to the internet at all.
    const vpc = new ec2.Vpc(this, 'Vpc', {
      ipAddresses: ec2.IpAddresses.cidr(NETWORK),
      maxAzs: 2,
      natGateways: 0,
      subnetConfiguration: [
        { name: 'public', subnetType: ec2.SubnetType.PUBLIC, cidrMask: 24 },
        { name: 'database', subnetType: ec2.SubnetType.PRIVATE_ISOLATED, cidrMask: 24 },
      ],
    });

    const db = new rds.DatabaseInstance(this, 'Database', {
      engine: rds.DatabaseInstanceEngine.postgres({ version: rds.PostgresEngineVersion.VER_16 }),
      instanceType: ec2.InstanceType.of(ec2.InstanceClass.T4G, ec2.InstanceSize.MICRO),
      vpc,
      vpcSubnets: { subnetType: ec2.SubnetType.PRIVATE_ISOLATED },
      credentials: rds.Credentials.fromGeneratedSecret('duress'),
      databaseName: 'duress',
      storageType: rds.StorageType.GP3,
      allocatedStorage: 20,
      maxAllocatedStorage: 50,
      storageEncrypted: true,
      publiclyAccessible: false,
      multiAz: spares,
      backupRetention: cdk.Duration.days(7),
      deletionProtection: true,
      removalPolicy: cdk.RemovalPolicy.SNAPSHOT,
      autoMinorVersionUpgrade: true,
    });

    // Seals administrators' authenticator secrets. 64 hexadecimal characters, as the server requires.
    const key = new Secret(this, 'SecretKey', {
      description: 'Duress Alarm: seals authenticator secrets. If lost, every administrator must set up sign-in again.',
      generateSecretString: { passwordLength: 64, excludePunctuation: true, excludeUppercase: true, excludeCharacters: 'ghijklmnopqrstuvwxyz' },
      removalPolicy: cdk.RemovalPolicy.RETAIN,
    });

    // Google's key for routes. The owner enters it in the AWS console, so it is never in GitHub. Deploying
    // leaves the entered key alone as long as this text stays the same.
    const routesKey = new Secret(this, 'RoutesKey', {
      description: 'Duress Alarm: the Google key for routes and arrival times. See deploy/aws/README.md.',
      secretStringValue: cdk.SecretValue.unsafePlainText('not-set'),
    });

    // Shows PlateWatch that a new link comes from this server. PlateWatch is given only its hash.
    const setupKey = new Secret(this, 'PlateWatchSetupKey', {
      description: 'Duress Alarm: the key for making links with PlateWatch. See deploy/aws/README.md.',
      generateSecretString: { passwordLength: 64, excludePunctuation: true, excludeUppercase: true, excludeCharacters: 'ghijklmnopqrstuvwxyz' },
    });

    // Records only ever name this exact domain, so the name of the zone above it is not needed.
    const zone = HostedZone.fromHostedZoneAttributes(this, 'Zone', { hostedZoneId: props.hostedZoneId, zoneName: props.domainName });
    const fromDb = (field: string) => ecs.Secret.fromSecretsManager(db.secret!, field);
    const server = new ApplicationLoadBalancedFargateService(this, 'Server', {
      cluster: new ecs.Cluster(this, 'Cluster', { vpc }),
      // Half this size signs on 100 officers in over 20 seconds, when the app gives up (server/test/shift.ts).
      // 1 GB is the least AWS offers with it. ARM costs about a fifth less.
      runtimePlatform: { cpuArchitecture: ecs.CpuArchitecture.ARM64, operatingSystemFamily: ecs.OperatingSystemFamily.LINUX },
      cpu: 512,
      memoryLimitMiB: 1024,
      desiredCount: spares ? 2 : 1,
      minHealthyPercent: 100,
      maxHealthyPercent: 200,
      circuitBreaker: { rollback: true },
      taskSubnets: { subnetType: ec2.SubnetType.PUBLIC },
      assignPublicIp: true,
      protocol: elb.ApplicationProtocol.HTTPS,
      sslPolicy: elb.SslPolicy.RECOMMENDED_TLS,
      certificate: new acm.Certificate(this, 'Certificate', { domainName: props.domainName, validation: acm.CertificateValidation.fromDns(zone) }),
      domainName: props.domainName,
      domainZone: zone,
      redirectHTTP: true,
      // Phones are pinged every 30 seconds, so a quiet connection is never idle this long.
      idleTimeout: cdk.Duration.seconds(120),
      taskImageOptions: {
        image: ecs.ContainerImage.fromAsset(fileURLToPath(new URL('../../..', import.meta.url)), { file: 'server/Dockerfile', platform: Platform.LINUX_ARM64 }),
        containerPort: PORT,
        environment: {
          PORT: String(PORT),
          DURESS_PUBLIC_URL: `https://${props.domainName}`,
          DURESS_TRUSTED_PROXIES: NETWORK,
          DURESS_DB_CA_FILE: '/app/rds-ca.pem',
          ...(props.plateWatchUrl ? { DURESS_PLATEWATCH_URL: props.plateWatchUrl } : {}),
          ...(props.platformKeySha256 ? { DURESS_PLATFORM_KEY_SHA256: props.platformKeySha256 } : {}),
        },
        secrets: {
          PGHOST: fromDb('host'), PGPORT: fromDb('port'), PGUSER: fromDb('username'), PGPASSWORD: fromDb('password'), PGDATABASE: fromDb('dbname'),
          DURESS_SECRET_KEY: ecs.Secret.fromSecretsManager(key),
          DURESS_ROUTES_KEY: ecs.Secret.fromSecretsManager(routesKey),
          DURESS_PLATEWATCH_SETUP_KEY: ecs.Secret.fromSecretsManager(setupKey),
        },
        logDriver: new ecs.AwsLogDriver({ streamPrefix: 'duress', logRetention: RetentionDays.ONE_MONTH }),
      },
    });
    // The health check includes the database. Switching to the standby takes a minute or two, and
    // both servers must outlast it rather than be replaced together.
    server.targetGroup.configureHealthCheck({ path: '/api/health', interval: cdk.Duration.seconds(30), timeout: cdk.Duration.seconds(5), healthyThresholdCount: 2, unhealthyThresholdCount: 6 });
    server.targetGroup.setAttribute('deregistration_delay.timeout_seconds', '15');
    db.connections.allowDefaultPortFrom(server.service, 'Duress Alarm server');

    this.#alarms(props, server, db);

    new cdk.CfnOutput(this, 'Url', { value: `https://${props.domainName}` });
    new cdk.CfnOutput(this, 'SetupKeyHashCommand', {
      value: `aws secretsmanager get-secret-value --region ${this.region} --secret-id ${setupKey.secretArn} --query SecretString --output text | tr -d '\\n' | sha256sum | cut -c1-64`,
    });
    // CivicMAPS commands (server/README.md) run as a task of the server itself, so the database lets them in.
    new cdk.CfnOutput(this, 'RunCommand', {
      value: [
        `aws ecs run-task --region ${this.region} --cluster ${server.cluster.clusterName} --launch-type FARGATE`,
        `--task-definition ${server.taskDefinition.family}`,
        `--network-configuration "awsvpcConfiguration={subnets=[${vpc.publicSubnets.map((s) => s.subnetId).join(',')}],securityGroups=[${server.service.connections.securityGroups.map((g) => g.securityGroupId).join(',')}],assignPublicIp=ENABLED}"`,
        `--overrides '{"containerOverrides":[{"name":"web","command":["node","src/cli.ts","list-clients"]}]}'`,
      ].join(' '),
    });
  }

  #alarms(props: DuressStackProps, server: ApplicationLoadBalancedFargateService, db: rds.DatabaseInstance): void {
    const topic = new Topic(this, 'Alarms', { displayName: `Duress Alarm ${props.environment}` });
    // Not EmailSubscription: it puts the address in the resource's name, which GitHub's public logs show.
    new Subscription(this, 'AlarmEmail', { topic, protocol: SubscriptionProtocol.EMAIL, endpoint: props.alarmEmail });
    const { BREACHING, NOT_BREACHING } = cloudwatch.TreatMissingData;
    const { LESS_THAN_THRESHOLD, GREATER_THAN_THRESHOLD, GREATER_THAN_OR_EQUAL_TO_THRESHOLD } = cloudwatch.ComparisonOperator;
    const add = (id: string, text: string, alarm: Omit<cloudwatch.AlarmProps, 'alarmDescription'>) => {
      const a = new cloudwatch.Alarm(this, id, { ...alarm, alarmDescription: `Duress Alarm ${props.environment}: ${text}` });
      a.addAlarmAction(new SnsAction(topic));
      a.addOkAction(new SnsAction(topic));
    };
    const healthy = server.targetGroup.metrics.healthyHostCount({ period: cdk.Duration.minutes(1), statistic: 'Minimum' });
    add('ServerDown', 'NO HEALTHY SERVER. Phones cannot sign on or report.', {
      metric: healthy, threshold: 1, comparisonOperator: LESS_THAN_THRESHOLD, evaluationPeriods: 2, treatMissingData: BREACHING,
    });
    if (props.environment === 'live') add('OneServer', 'only one healthy server for 10 minutes. The service works but has no spare.', {
      metric: healthy, threshold: 2, comparisonOperator: LESS_THAN_THRESHOLD, evaluationPeriods: 10, treatMissingData: BREACHING,
    });
    add('ServerErrors', '5 or more server errors in 5 minutes. See the server log.', {
      metric: server.targetGroup.metrics.httpCodeTarget(elb.HttpCodeTarget.TARGET_5XX_COUNT, { period: cdk.Duration.minutes(5), statistic: 'Sum' }),
      threshold: 5, comparisonOperator: GREATER_THAN_OR_EQUAL_TO_THRESHOLD, evaluationPeriods: 1, treatMissingData: NOT_BREACHING,
    });
    add('DatabaseCpu', 'database CPU above 80% for 15 minutes.', {
      metric: db.metricCPUUtilization({ period: cdk.Duration.minutes(5) }), threshold: 80, comparisonOperator: GREATER_THAN_THRESHOLD, evaluationPeriods: 3,
    });
    add('DatabaseStorage', 'database has less than 2 GB free. It grows by itself to 50 GB; past that, raise maxAllocatedStorage.', {
      metric: db.metricFreeStorageSpace({ period: cdk.Duration.minutes(5) }), threshold: 2 * 1024 ** 3, comparisonOperator: LESS_THAN_THRESHOLD, evaluationPeriods: 1,
    });
  }
}
