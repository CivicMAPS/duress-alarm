/** Authenticator app codes (RFC 6238: SHA-1, 6 digits, 30 seconds) and keeping their secrets sealed. */
import { createCipheriv, createDecipheriv, createHmac, randomBytes, timingSafeEqual } from 'node:crypto';

export const stepAt = (ms: number): number => Math.floor(ms / 30_000);

export function totpCode(secret: Buffer, step: number): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(step));
  const mac = createHmac('sha1', secret).update(counter).digest();
  const at = mac[19]! & 15;
  return String((mac.readUInt32BE(at) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

/** The step a code belongs to, or null. A clock may be one step out. A step works only once. */
export function matchTotp(secret: Buffer, code: string, now: number, lastStep: number | null): number | null {
  if (!/^\d{6}$/.test(code)) return null;
  for (const step of [stepAt(now), stepAt(now) - 1, stepAt(now) + 1]) {
    if (lastStep !== null && step <= lastStep) continue;
    if (timingSafeEqual(Buffer.from(totpCode(secret, step)), Buffer.from(code))) return step;
  }
  return null;
}

export function base32(data: Buffer): string {
  const bits = [...data].map((b) => b.toString(2).padStart(8, '0')).join('');
  return (bits.match(/.{1,5}/g) ?? []).map((five) => 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'[parseInt(five.padEnd(5, '0'), 2)]).join('');
}

export function otpauthUri(secret: Buffer, email: string): string {
  const issuer = encodeURIComponent('CivicMAPS Duress Alarm');
  return `otpauth://totp/${issuer}:${encodeURIComponent(email)}?secret=${base32(secret)}&issuer=${issuer}`;
}

/** AES-256-GCM: 12-byte nonce, 16-byte tag, then the data, in base64. */
export function seal(key: Buffer, plain: Buffer): string {
  const nonce = randomBytes(12);
  const c = createCipheriv('aes-256-gcm', key, nonce);
  const data = Buffer.concat([c.update(plain), c.final()]);
  return Buffer.concat([nonce, c.getAuthTag(), data]).toString('base64');
}

export function openSealed(key: Buffer, sealed: string): Buffer {
  const all = Buffer.from(sealed, 'base64');
  const d = createDecipheriv('aes-256-gcm', key, all.subarray(0, 12), { authTagLength: 16 });
  d.setAuthTag(all.subarray(12, 28));
  return Buffer.concat([d.update(all.subarray(28)), d.final()]);
}
