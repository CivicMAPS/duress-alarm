import { createHash } from 'node:crypto';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';

/** PlateWatch as its server/duressLink.ts answers, kept in memory. */
export interface Code1 { id: string; officerNumber: string; officerName: string | null; raisedAt: number; alarm: string | null; status: string; outcome?: string; closedBy?: string; position?: unknown }
export const pw = { code1s: [] as Code1[], bodies: [] as any[], keys: new Set<string>(), mode: 'ok' as 'ok' | 'down' | 'refuse' | 'silent', lose: 0,
  /** The link key PlateWatch holds, as a hash. Undefined: any key will do. */
  hash: undefined as string | null | undefined,
  /** What becomes of the next PUTs and DELETEs. `unheard`: done, but the answer is lost. `slow`: lost, and done only later.
   *  `replaced`: done, but the answer is lost and someone puts another key in its place. */
  next: [] as ('unheard' | 'slow' | 'replaced' | 'proxy401' | 'proxy404' | 'down')[], calls: [] as { method: string; auth: string; body: any }[],
  /** Happens once, after PlateWatch has the next alarms and before it answers. */
  during: null as (() => Promise<unknown>) | null };
function answer(b: any) {
  for (const e of b.ended) for (const c of pw.code1s) if (c.status === 'active' && c.officerNumber === e.officerNumber && (e.alerts.includes(c.id) || c.alarm === e.id)) Object.assign(c, { status: e.status, outcome: e.outcome, closedBy: e.by });
  const linked: { alarm: string; alert: string }[] = [];
  for (const a of b.alarms) {
    if (!a.alerts.length) {
      let c = pw.code1s.find((x) => x.alarm === a.id) ?? pw.code1s.find((x) => x.status === 'active' && x.officerNumber === a.officerNumber);
      if (!c) pw.code1s.push(c = { id: a.id, officerNumber: a.officerNumber, officerName: a.officerName, raisedAt: a.raisedAt, alarm: a.id, status: 'active' });
      linked.push({ alarm: a.id, alert: c.id });
    }
    for (const c of pw.code1s) if (a.alerts.includes(c.id) || linked.some((l) => l.alarm === a.id && l.alert === c.id)) Object.assign(c, { alarm: a.id, position: a.position });
  }
  const asked = [...b.alarms.flatMap((a: any) => a.alerts), ...linked.map((l) => l.alert)];
  return {
    linked, failed: 0, open: pw.code1s.filter((c) => c.status === 'active'),
    closed: pw.code1s.filter((c) => c.status !== 'active' && asked.includes(c.id)).map((c) => ({ id: c.id, status: c.status, outcome: c.outcome ?? null, closedBy: c.closedBy ?? null })),
  };
}


export const SETUP_KEY = 'set-up-key-'.padEnd(43, 'x');
export const sha256 = (s: string) => createHash('sha256').update(s).digest('hex');
export const addressOf = (server: Server) => `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
/** Part 2 of docs/contracts/platewatch-link-control.md. */
function setKey(method: string, path: string, key: string, body: any): [number, object] {
  if (method === 'PUT') {
    if (key !== SETUP_KEY) return [401, { error: 'setup_key' }];
    if (!path.startsWith('/api/duress-link/com/')) return [404, { error: 'not_found' }];
    if (pw.hash && pw.hash !== body.keySha256) return [409, { error: 'already_linked' }];
    pw.hash = body.keySha256;
    return [200, { linked: true }];
  }
  if (!pw.hash || sha256(key) !== pw.hash) return [401, { error: 'link_key' }];
  if (pw.code1s.some((c) => c.status === 'active' && c.alarm)) return [409, { error: 'alarm_open' }];
  pw.hash = null;
  return [200, { linked: false }];
}

export async function startPlateWatch(): Promise<Server> {
  const server = createServer((req, res) => {
    let text = '';
    req.on('data', (d) => { text += d; });
    req.on('end', async () => {
      const say = (status: number, out: object) => res.writeHead(status, { 'content-type': 'application/json' }).end(JSON.stringify(out));
      const key = (req.headers.authorization ?? '').replace('Bearer ', ''), body = text ? JSON.parse(text) : null;
      if (pw.mode === 'silent') return;
      if (pw.mode === 'down') return say(503, {});
      if (pw.mode === 'refuse') return say(401, {});
      if (req.method !== 'POST') {
        pw.calls.push({ method: req.method!, auth: key, body });
        const how = pw.next.shift();
        if (how === 'proxy401') return say(401, { message: 'Who are you?' });
        if (how === 'proxy404') return say(404, {});
        if (how === 'down') return say(503, {});
        if (how === 'slow') return void setTimeout(() => setKey(req.method!, req.url!, key, body), 600);
        const [status, out] = setKey(req.method!, req.url!, key, body);
        if (how === 'replaced') pw.hash = sha256('another');
        return how === 'unheard' || how === 'replaced' ? req.socket.destroy() : say(status, out);
      }
      if (pw.hash !== undefined && (!pw.hash || sha256(key) !== pw.hash)) return say(401, { error: 'link_key' });
      pw.keys.add(req.headers.authorization ?? '');
      pw.bodies.push(body);
      const during = pw.during;
      pw.during = null;
      await during?.();
      const out = answer(body);
      if (pw.lose > 0 && pw.lose--) return req.socket.destroy();
      say(200, out);
    });
  });
  await new Promise<void>((r) => { server.listen(0, '127.0.0.1', r); });
  return server;
}
