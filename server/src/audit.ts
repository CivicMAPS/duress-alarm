import type { Queryable } from './db.ts';

export interface AuditEntry { actor: string; action: string; subject?: string; detail?: Record<string, unknown> }

/** Record a change. Call it in the same transaction as the change. Never put a password in `detail`. */
export async function record(q: Queryable, e: AuditEntry): Promise<void> {
  await q.query('insert into audit (actor, action, subject, detail) values ($1, $2, $3, $4)',
    [e.actor, e.action, e.subject ?? null, JSON.stringify(e.detail ?? {})]);
}
