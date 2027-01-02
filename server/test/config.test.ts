import { expect, test } from 'vitest';
import { readConfig } from '../src/config.ts';

const env = { DURESS_SECRET_KEY: 'a'.repeat(64), DURESS_PUBLIC_URL: 'https://duress.test' };

test('there are routes only once a key has been entered', () => {
  for (const key of [undefined, '', ' ', 'not-set', ' not-set\n']) expect(readConfig({ ...env, DURESS_ROUTES_KEY: key }).router, String(key)).toBeUndefined();
  expect(readConfig({ ...env, DURESS_ROUTES_KEY: 'a-key\n' }).router).toBeTypeOf('function');
});

test('linking from CivicMAPS Platform is off until its settings are entered, and a wrong one never stops the server', () => {
  const set = (v: Record<string, string>) => { const { plateWatchUrl, plateWatchSetupKey, platformKeySha256 } = readConfig({ ...env, ...v }); return { plateWatchUrl, plateWatchSetupKey, platformKeySha256 }; };
  const off = { plateWatchUrl: undefined, plateWatchSetupKey: undefined, platformKeySha256: undefined };
  expect(set({})).toEqual(off);
  expect(set({ DURESS_PLATEWATCH_URL: '', DURESS_PLATEWATCH_SETUP_KEY: 'not-set', DURESS_PLATFORM_KEY_SHA256: 'not-set\n' })).toEqual(off);
  expect(set({ DURESS_PLATEWATCH_URL: 'http://platewatch.example', DURESS_PLATFORM_KEY_SHA256: 'the key itself' })).toEqual(off);
  expect(set({ DURESS_PLATEWATCH_URL: 'https://platewatch.example', DURESS_PLATEWATCH_SETUP_KEY: 'k\n', DURESS_PLATFORM_KEY_SHA256: 'a'.repeat(64) }))
    .toEqual({ plateWatchUrl: 'https://platewatch.example', plateWatchSetupKey: 'k', platformKeySha256: 'a'.repeat(64) });
});
