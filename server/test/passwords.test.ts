import { expect, test } from 'vitest';
import { hashPassword, passwordProblem, temporaryPassword, verifyOrBurn } from '../src/passwords.ts';
import { clientIdOf, hashToken, issueToken } from '../src/tokens.ts';

test('a password matches only its own hash', async () => {
  const stored = await hashPassword('four plain words here');
  expect(stored).toMatch(/^[a-f0-9]{32}:[a-f0-9]{128}$/);
  expect(await verifyOrBurn('four plain words here', stored)).toBe(true);
  expect(await verifyOrBurn('four plain words herf', stored)).toBe(false);
  expect(await verifyOrBurn('anything', undefined)).toBe(false);
});

test('a password is 12 to 256 characters and not only spaces', () => {
  expect(passwordProblem('elevenchars')).toBe('Use at least 12 characters.');
  expect(passwordProblem('twelve chars')).toBeNull();
  expect(passwordProblem('x'.repeat(257))).toBe('Use at most 256 characters.');
  expect(passwordProblem(' '.repeat(12))).toBe('A password cannot be only spaces.');
});

test('a temporary password has 16 characters with no look-alikes', () => {
  expect(temporaryPassword()).toMatch(/^[a-hjkmnp-zA-HJ-NP-Z2-9]{16}$/);
  expect(temporaryPassword()).not.toBe(temporaryPassword());
});

test('a token names its client and is stored only as a hash', () => {
  const id = '0b8f2c1e-1111-4222-8333-444455556666';
  const { token, hash } = issueToken(id);
  expect(clientIdOf(token)).toBe(id);
  expect(hash).toBe(hashToken(token));
  expect(hash).not.toContain(token.split('.')[1]);
  for (const bad of ['', 'x.y', `${token}.z`, token.slice(1)]) expect(clientIdOf(bad)).toBeNull();
});
