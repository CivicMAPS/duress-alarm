import { randomBytes } from 'node:crypto';
import { expect, test } from 'vitest';
import { base32, matchTotp, openSealed, seal, stepAt, totpCode } from '../src/totp.ts';

const RFC = Buffer.from('12345678901234567890');

test.each([[59, '287082'], [1111111109, '081804'], [1111111111, '050471'], [1234567890, '005924'], [2000000000, '279037']])(
  'RFC 6238 code at %i seconds', (seconds, code) => expect(totpCode(RFC, stepAt(seconds * 1000))).toBe(code));

test('a code works one step either side, and only once', () => {
  const now = 1_800_000_000_000, step = stepAt(now);
  for (const d of [-1, 0, 1]) expect(matchTotp(RFC, totpCode(RFC, step + d), now, null)).toBe(step + d);
  for (const d of [-2, 2]) expect(matchTotp(RFC, totpCode(RFC, step + d), now, null)).toBeNull();
  expect(matchTotp(RFC, totpCode(RFC, step), now, step)).toBeNull();
  expect(matchTotp(RFC, totpCode(RFC, step), now, step - 1)).toBe(step);
  expect(matchTotp(RFC, '12345', now, null)).toBeNull();
});

test('base32 matches RFC 4648', () => {
  expect(base32(Buffer.from('foobar'))).toBe('MZXW6YTBOI');
  expect(base32(Buffer.from('fooba'))).toBe('MZXW6YTB');
});

test('a sealed secret opens only with the right key and unchanged', () => {
  const key = randomBytes(32), sealed = seal(key, RFC);
  expect(openSealed(key, sealed)).toEqual(RFC);
  expect(sealed).not.toBe(seal(key, RFC));
  expect(() => openSealed(randomBytes(32), sealed)).toThrow();
  const changed = Buffer.from(sealed, 'base64');
  changed[changed.length - 1]! ^= 1;
  expect(() => openSealed(key, changed.toString('base64'))).toThrow();
});
