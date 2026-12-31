import type { FastifyInstance, LightMyRequestResponse } from 'fastify';
import { stepAt, totpCode } from '../src/totp.ts';

export const ORIGIN = 'https://duress.test';

const B32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
function unbase32(s: string): Buffer {
  const bits = [...s].map((c) => B32.indexOf(c).toString(2).padStart(5, '0')).join('');
  return Buffer.from(bits.match(/.{8}/g)!.map((b) => parseInt(b, 2)));
}

/** What an authenticator app does with the scanned address. `ahead` is in 30-second steps. */
export const codeFrom = (otpauthUri: string, ahead = 0) =>
  totpCode(unbase32(new URL(otpauthUri).searchParams.get('secret')!), stepAt(Date.now()) + ahead);

export const post = (app: FastifyInstance, path: string, payload: object = {}, headers: Record<string, string> = {}) =>
  app.inject({ method: 'POST', url: `/api/admin/${path}`, payload, headers: { origin: ORIGIN, ...headers } });

export const cookieOf = (r: LightMyRequestResponse) => {
  const c = r.cookies.find((x) => x.name === '__Host-duress');
  return c ? `${c.name}=${c.value}` : '';
};

/** Sign a new administrator in all the way. Returns the cookie header, the authenticator address and the code it used. */
export async function signInNew(app: FastifyInstance, code: string, email: string, password: string, origin = ORIGIN): Promise<{ cookie: string; uri: string; used: string }> {
  const from = { origin };
  const { challenge } = (await post(app, 'sign-in', { code, email, password }, from)).json();
  const { otpauthUri: uri } = (await post(app, 'enrol', { challenge }, from)).json();
  const used = codeFrom(uri);
  return { cookie: cookieOf(await post(app, 'verify', { challenge, totp: used }, from)), uri, used };
}
