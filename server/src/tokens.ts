import { createHash, randomBytes } from 'node:crypto';

const TOKEN = /^([0-9a-f]{32})\.[A-Za-z0-9_-]{43}$/;

export const hashToken = (token: string): string => createHash('sha256').update(token).digest('hex');

/** A session token. It starts with the client's id, so the server knows which schema to look in. */
export function issueToken(clientId: string): { token: string; hash: string } {
  const token = `${clientId.replaceAll('-', '')}.${randomBytes(32).toString('base64url')}`;
  return { token, hash: hashToken(token) };
}

export function clientIdOf(token: string): string | null {
  const id = TOKEN.exec(token)?.[1];
  return id ? id.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5') : null;
}
