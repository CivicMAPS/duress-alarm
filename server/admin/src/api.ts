import { useCallback, useEffect, useRef, useState } from 'react';

export type Status = 'not_ready' | 'not_heard' | 'ready' | 'signed_off' | 'disabled';
export interface Me { id: string; name: string; clientName: string; timeZone: string; underReview: boolean }
export interface PhoneRow { id: string; lastName: string; number: string; status: Status; problems: string[]; heardAt: string | null; appVersion: string | null }
export interface Phone extends PhoneRow { email: string; disabled: boolean }
export interface PhoneList { counts: Record<Status, number>; total: number; rows: PhoneRow[] }
export interface Administrator { id: string; name: string; email: string; signInSetUp: boolean; disabled: boolean }
export interface Settings { minAppVersion: string; recoveryName: string | null; recoveryContact: string | null; licensedPlateWatch: boolean }

export class ApiError extends Error {
  code: string;
  body: Record<string, unknown>;
  constructor(code: string, body: Record<string, unknown> = {}) {
    super(code);
    this.code = code;
    this.body = body;
  }
}

/** How far this computer's clock is behind the server's. */
let skew = 0;
export const serverNow = () => Date.now() + skew;

let signedOut: (code: string) => void = () => undefined;
export const onSignedOut = (f: typeof signedOut) => { signedOut = f; };

export async function api<T = void>(method: string, path: string, body?: unknown, automatic = false): Promise<T> {
  let r: Response;
  try {
    r = await fetch(`/api/admin/${path}`, {
      method,
      signal: AbortSignal.timeout(15_000),
      headers: { ...(body === undefined ? {} : { 'content-type': 'application/json' }), ...(automatic ? { 'x-automatic': '1' } : {}) },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  } catch {
    throw new ApiError('no_connection');
  }
  const date = Date.parse(r.headers.get('date') ?? '');
  if (date) skew = date - Date.now();
  const data = r.status === 204 ? undefined : await r.json().catch(() => ({}));
  if (r.ok) return data as T;
  const code = String(data?.error ?? 'server_problem');
  if (r.status === 401 && ['signed_out', 'not_signed_in'].includes(code)) signedOut(code);
  throw new ApiError(code, data);
}

const REFRESH_MS = 5_000;

/** Reads `path` now and every 5 seconds while the page is visible. `staleSince` is set while it cannot. */
export function useLive<T>(path: string) {
  const [state, setState] = useState<{ path: string; data: T; at: number }>();
  const [failed, setFailed] = useState<{ path: string; code: string }>();
  const newest = useRef(0);
  const load = useCallback(async (automatic: boolean) => {
    const mine = ++newest.current;
    try {
      const data = await api<T>('GET', path, undefined, automatic);
      if (mine !== newest.current) return;
      setState({ path, data, at: serverNow() });
      setFailed(undefined);
    } catch (e) {
      if (mine === newest.current) setFailed({ path, code: (e as ApiError).code });
    }
  }, [path]);
  useEffect(() => {
    void load(false);
    const refresh = () => { if (!document.hidden) void load(true); };
    const timer = setInterval(refresh, REFRESH_MS);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      newest.current++;
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [load]);
  const current = state?.path === path ? state : undefined;
  const problem = failed?.path === path ? failed.code : undefined;
  return { data: current?.data, readAt: current?.at ?? 0, problem, staleSince: problem && current ? current.at : undefined, reload: () => load(false) };
}
