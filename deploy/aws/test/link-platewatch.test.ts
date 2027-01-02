import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, test } from 'vitest';

/** Stands in for the AWS tools: answers as they do, and keeps each command it was asked to run. */
const AWS = `#!/bin/bash
case "$1 $2" in
  'cloudformation describe-stacks') echo "aws ecs run-task --region r --cluster C1 --overrides '{\\"example\\":1}'";;
  'ecs run-task') while [ "$1" != --overrides ]; do shift; done; echo "$2" >> "$KEPT"; echo arn:aws:ecs:r:1:task/C1/abc;;
  'ecs describe-tasks') printf 'def:1\\t%s\\n' "$EXIT";;
  'ecs describe-task-definition') echo group;;
  'logs get-log-events') tail -1 "$KEPT" | grep -q link-platewatch && echo "duress-link --key-sha256 abc" || echo Changed.;;
esac`;

function run(EXIT: string, input = 'TEST\nplatewatch.example.com\ncom\nparking\n') {
  const dir = mkdtempSync(join(tmpdir(), 'duress-'));
  writeFileSync(join(dir, 'aws'), AWS);
  chmodSync(join(dir, 'aws'), 0o755);
  const KEPT = join(dir, 'kept');
  const r = spawnSync('bash', [new URL('../link-platewatch.sh', import.meta.url).pathname], {
    encoding: 'utf8', input, env: { ...process.env, PATH: `${dir}:${process.env.PATH}`, KEPT, EXIT },
  });
  const asked = existsSync(KEPT) ? readFileSync(KEPT, 'utf8').trim().split('\n').map((l) => JSON.parse(l).containerOverrides[0].command) : [];
  return { ...r, asked };
}

test('allows the client the link, makes the key, and shows the command for PlateWatch', () => {
  const r = run('0');
  expect(r.status, r.stderr).toBe(0);
  expect(r.asked).toEqual([
    ['node', 'src/cli.ts', 'set-client', '--code=TEST', '--platewatch=on'],
    ['node', 'src/cli.ts', 'link-platewatch', '--code=TEST', '--url=https://platewatch.example.com/api/duress-link/com/parking'],
  ]);
  expect(r.stdout).toContain('duress-link --key-sha256 abc');
});

test('stops at the first command that fails', () => {
  const r = run('1');
  expect(r.status).toBe(1);
  expect(r.asked).toHaveLength(1);
  expect(r.stdout).toContain('did not work');
});

test('asks AWS for nothing when an answer is not one it can use', () => {
  const r = run('0', 'TEST\nhttps://platewatch.example.com/\ncom\nparking\n');
  expect(r.status).toBe(1);
  expect(r.asked).toEqual([]);
});
