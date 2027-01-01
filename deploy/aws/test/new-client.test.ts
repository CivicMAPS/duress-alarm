import { spawnSync } from 'node:child_process';
import { scryptSync } from 'node:crypto';
import { chmodSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, test } from 'vitest';

/** Stands in for the AWS tools: answers as they do, and keeps what it was asked to run. */
const AWS = `#!/bin/bash
case "$1 $2" in
  'cloudformation describe-stacks') echo "aws ecs run-task --region r --cluster C1 --network-configuration \\"awsvpcConfiguration={subnets=[a,b]}\\" --overrides '{\\"example\\":1}'";;
  'ecs run-task') printf '%s\\n' "$@" > "$KEPT"; echo arn:aws:ecs:r:1:task/C1/abc;;
  'ecs describe-tasks') printf 'def:1\\t%s\\n' "$EXIT";;
  'ecs describe-task-definition') echo group;;
  'logs get-log-events') [[ "$*" == *duress/web/abc* ]] && echo "$SAID";;
esac`;

function run(EXIT: string, SAID: string) {
  const dir = mkdtempSync(join(tmpdir(), 'duress-'));
  writeFileSync(join(dir, 'aws'), AWS);
  chmodSync(join(dir, 'aws'), 0o755);
  const KEPT = join(dir, 'kept');
  const r = spawnSync('bash', [new URL('../new-client.sh', import.meta.url).pathname], {
    encoding: 'utf8', input: 'TEST\nSmith\'s "Test" $HOME\nAlex Example\nalex@example.com\n\n', env: { ...process.env, PATH: `${dir}:${process.env.PATH}`, KEPT, EXIT, SAID },
  });
  return { ...r, args: readFileSync(KEPT, 'utf8').trim().split('\n') };
}

test('a new client: AWS gets what was typed and the hash, never the password', () => {
  const r = run('0', 'Created TEST.');
  expect(r.status, r.stderr).toBe(0);
  expect(r.stdout).toContain('Created TEST.');
  const password = /Temporary password: (\S{16})\n/.exec(r.stdout)![1]!;
  expect(r.args.join('\n')).not.toContain(password);
  expect(r.args).toContain('awsvpcConfiguration={subnets=[a,b]}');
  const { command } = JSON.parse(r.args[r.args.indexOf('--overrides') + 1]!).containerOverrides[0];
  expect(command.slice(0, -1)).toEqual(['node', 'src/cli.ts', 'create-client', '--code=TEST', '--name=Smith\'s "Test" $HOME',
    '--time-zone=Australia/Sydney', '--admin-email=alex@example.com', '--admin-name=Alex Example']);
  const [salt, hash] = command.at(-1).replace('--admin-hash=', '').split(':');
  expect(scryptSync(password, salt, 64).toString('hex')).toBe(hash);
});

test('a new client that fails says so, with the reason', () => {
  const r = run('1', 'The code TEST is already used.');
  expect(r.status).toBe(1);
  expect(r.stdout).toContain('already used');
  expect(r.stdout).toContain('did not work');
});
