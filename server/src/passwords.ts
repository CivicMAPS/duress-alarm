/** Passwords, stored as PlateWatch stores them (scrypt, `salt:hash` in hexadecimal). */
import { randomBytes, randomInt, scrypt, timingSafeEqual } from 'node:crypto';
import { Refusal } from './refusal.ts';

const STORED = /^[a-f0-9]{32}:[a-f0-9]{128}$/;

/**
 * Two at a time, because each uses a worker thread and a whole CPU core. The rest wait: at the start
 * of a shift many officers sign on together, and none may be turned away.
 */
const AT_ONCE = 2;
const MAX_WAITING = 200;
let running = 0;
const waiting: (() => void)[] = [];

async function derive(password: string, salt: string): Promise<Buffer> {
  if (running >= AT_ONCE) {
    if (waiting.length >= MAX_WAITING) throw new Refusal(503, 'busy');
    await new Promise<void>((go) => waiting.push(go));
  } else running++;
  try {
    return await new Promise((ok, fail) => scrypt(password, salt, 64, (e, key) => (e ? fail(e) : ok(key))));
  } finally {
    const next = waiting.shift();
    if (next) next(); // Takes over this place, so `running` does not change.
    else running--;
  }
}

export async function hashPassword(password: string): Promise<string> {
  const salt = randomBytes(16).toString('hex');
  return `${salt}:${(await derive(password, salt)).toString('hex')}`;
}

const NOBODY = `${'0'.repeat(32)}:${'0'.repeat(128)}`;

/** Check a password, taking the same time when there is no account (`stored` undefined). */
export async function verifyOrBurn(password: string, stored: string | undefined): Promise<boolean> {
  const real = stored !== undefined && STORED.test(stored);
  const [salt, hash] = (real ? stored : NOBODY).split(':') as [string, string];
  const same = timingSafeEqual(await derive(password, salt), Buffer.from(hash, 'hex'));
  return real && same;
}

export function passwordProblem(p: string): string | null {
  if (p.length < 12) return 'Use at least 12 characters.';
  if (p.length > 256) return 'Use at most 256 characters.';
  if (!p.trim()) return 'A password cannot be only spaces.';
  return null;
}

/** 16 characters, without look-alikes such as l and 1. */
export function temporaryPassword(): string {
  const alphabet = 'abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  return Array.from({ length: 16 }, () => alphabet[randomInt(alphabet.length)]).join('');
}

/** How long an administrator's temporary password works. */
export const TEMPORARY_HOURS = 72;
