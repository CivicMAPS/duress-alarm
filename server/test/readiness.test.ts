import { expect, test } from 'vitest';
import { isOlder, phoneStatus, SETUP_KEYS } from '../src/readiness.ts';

const now = new Date('2026-12-31T04:00:00Z');
const good = {
  disabled: false, openSession: true, heardAt: new Date(now.getTime() - 9_000), now,
  setup: Object.fromEntries(SETUP_KEYS.map((k) => [k, true])), appVersion: '1.0.0', minAppVersion: '1.0.0',
};

test('ready only when everything is right', () => expect(phoneStatus(good)).toEqual({ status: 'ready', problems: [] }));
test('disabled comes first', () => expect(phoneStatus({ ...good, disabled: true, openSession: false }).status).toBe('disabled'));
test('then signed off', () => expect(phoneStatus({ ...good, openSession: false, heardAt: null }).status).toBe('signed_off'));
test('quiet for more than five minutes is not heard from', () => {
  expect(phoneStatus({ ...good, heardAt: new Date(now.getTime() - 300_000) }).status).toBe('ready');
  expect(phoneStatus({ ...good, heardAt: new Date(now.getTime() - 300_001) }).status).toBe('not_heard');
  expect(phoneStatus({ ...good, heardAt: null }).status).toBe('not_heard');
});
test('a setting that is off or missing is a problem', () => {
  const { location: _gone, ...rest } = good.setup;
  expect(phoneStatus({ ...good, setup: { ...rest, doNotDisturb: false } })).toEqual({ status: 'not_ready', problems: ['location', 'doNotDisturb'] });
});
test('an old app is a problem, and versions compare as numbers', () => {
  expect(phoneStatus({ ...good, minAppVersion: '1.0.1' })).toEqual({ status: 'not_ready', problems: ['appVersion'] });
  expect(isOlder('1.9.0', '1.10.0')).toBe(true);
  expect(isOlder('1.10.0', '1.9.0')).toBe(false);
  expect(isOlder('1.0.0', '1.0.0')).toBe(false);
});
