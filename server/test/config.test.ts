import { expect, test } from 'vitest';
import { readConfig } from '../src/config.ts';

const env = { DURESS_SECRET_KEY: 'a'.repeat(64), DURESS_PUBLIC_URL: 'https://duress.test' };

test('there are routes only once a key has been entered', () => {
  for (const key of [undefined, '', ' ', 'not-set', ' not-set\n']) expect(readConfig({ ...env, DURESS_ROUTES_KEY: key }).router, String(key)).toBeUndefined();
  expect(readConfig({ ...env, DURESS_ROUTES_KEY: 'a-key\n' }).router).toBeTypeOf('function');
});
