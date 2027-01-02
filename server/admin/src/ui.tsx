import { Check, CircleAlert, CircleCheck, Info, Lock, LogOut, TriangleAlert, WifiOff, type LucideIcon } from 'lucide-react';
import { useEffect, useId, useRef, useState, type FormEvent, type InputHTMLAttributes, type ReactNode } from 'react';
import { ApiError, serverNow, type Outcome, type Status } from './api.ts';

type Tone = 'ok' | 'warn' | 'idle' | 'wait' | 'emer';

export function Pill({ tone, icon: Icon = Check, children }: { tone: Tone; icon?: LucideIcon; children: ReactNode }) {
  return <span className={`pill ${tone}`}><Icon size={15} strokeWidth={2.4} aria-hidden />{children}</span>;
}

export const STATUS: Record<Status, { tone: Tone; icon: LucideIcon; label: string }> = {
  ready: { tone: 'ok', icon: CircleCheck, label: 'READY' },
  not_ready: { tone: 'warn', icon: TriangleAlert, label: 'NOT READY' },
  not_heard: { tone: 'warn', icon: WifiOff, label: 'NOT HEARD FROM' },
  signed_off: { tone: 'idle', icon: LogOut, label: 'SIGNED OFF' },
  disabled: { tone: 'idle', icon: Lock, label: 'DISABLED' },
};
export const StatusPill = ({ status, count }: { status: Status; count?: number }) =>
  <Pill tone={STATUS[status].tone} icon={STATUS[status].icon}>{count === undefined ? '' : `${count} `}{STATUS[status].label}</Pill>;

const SETUP: Record<string, string> = {
  overlay: 'Appear on top', notifications: 'Notifications', fullScreen: 'Full screen alarms', location: 'Location', exactAlarm: 'Alarms and reminders',
  battery: 'Unrestricted battery use', installUpdates: 'Installing updates',
};
export const problemText = (key: string) =>
  (key === 'appVersion' ? 'App is too old' : key === 'doNotDisturb' ? 'Do Not Disturb can block alarms' : `${SETUP[key] ?? key} is off`);

export function Note({ tone, children }: { tone: Tone; children: ReactNode }) {
  const Icon = tone === 'warn' ? TriangleAlert : tone === 'emer' ? CircleAlert : Info;
  return <div className={`note ${tone}`}><Icon size={22} aria-hidden /><div>{children}</div></div>;
}
export const ErrorNote = ({ children }: { children: ReactNode }) => <div role="alert">{children ? <Note tone="emer">{children}</Note> : null}</div>;

/** Says when the information on the page stopped being current. */
export function Stale({ since, zone }: { since: number | undefined; zone: string }) {
  if (!since) return null;
  return <div role="alert"><Note tone="warn"><b>Not updating since {clock(since, zone)}</b><br />The server cannot be reached. What you see below may have changed.</Note></div>;
}

export function Field({ label, hint, ...input }: { label: string; hint?: string } & InputHTMLAttributes<HTMLInputElement>) {
  const id = useId();
  return (
    <div className="fld">
      <label htmlFor={id}>{label}</label>
      <input id={id} {...(hint ? { 'aria-describedby': `${id}-hint` } : {})} {...input} />
      {hint ? <span className="muted" id={`${id}-hint`}>{hint}</span> : null}
    </div>
  );
}

/** A form that shows one message when it fails and cannot be sent twice. */
export function Form({ submit, button, children, also }: { submit: () => Promise<void>; button: string; children: ReactNode; also?: ReactNode }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function send(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await submit();
    } catch (x) {
      setError(message(x));
    }
    setBusy(false);
  }
  return (
    <form onSubmit={send}>
      {children}
      <ErrorNote>{error}</ErrorNote>
      <div className="bar"><button className="btn" disabled={busy}>{button}</button>{also}</div>
    </form>
  );
}

export function Confirm({ title, action, yes, close, children }: { title: string; action: string; yes: () => Promise<void>; close: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => { ref.current?.showModal(); }, []);
  return (
    <dialog ref={ref} aria-labelledby={id} onClose={close}>
      <h2 id={id}>{title}</h2>
      <div>{children}</div>
      <Form button={action} submit={async () => { await yes(); close(); }} also={<button type="button" className="btn alt" onClick={close}>Keep as it is</button>}>{null}</Form>
    </dialog>
  );
}

export function TemporaryPassword({ password, name }: { password: string; name: string }) {
  return (
    <Note tone="wait">
      <b>Temporary password for {name}</b>
      <div className="secret mono" data-testid="temporary-password">{password}</div>
      Give it to them in person or by phone. It is shown only now, works for 72 hours, and must be changed at first sign on.
    </Note>
  );
}

const parts = (ms: number, zone: string, o: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-AU', { timeZone: zone, hourCycle: 'h23', ...o }).format(ms);
export const clock = (ms: number, zone: string) => parts(ms, zone, { hour: '2-digit', minute: '2-digit' });

const SECONDS = { hour: '2-digit', minute: '2-digit', second: '2-digit' } as const;
const DATE = { day: '2-digit', month: '2-digit', year: 'numeric' } as const;
export const time = (at: string, zone: string) => parts(Date.parse(at), zone, SECONDS);
export const when = (at: string, zone: string) => `${parts(Date.parse(at), zone, DATE)} ${time(at, zone)}`;

export const OUTCOME: Record<Outcome, string> = {
  threat_resolved: 'Threat resolved', false_alarm: 'False alarm', activated_in_error: 'Activated in error', closed_by_administrator: 'Closed by administrator',
  closed_in_platewatch: 'Closed in PlateWatch',
};

/** `shown` is the page on screen, which can still be the one before `page`. */
export function Pager({ page, shown, rows, total, go }: { page: number; shown: number; rows: number; total: number; go: (page: number) => void }) {
  const first = (shown - 1) * 25 + 1;
  return (
    <div className="bar">
      <span className="muted g" role="status">{first} to {first + rows - 1} of {total}</span>
      <button className="btn alt" disabled={page === 1} onClick={() => go(page - 1)}>Previous</button>
      <button className="btn alt" disabled={page * 25 >= total} onClick={() => go(page + 1)}>Next</button>
    </div>
  );
}

/** Recent times count up. Older ones are dates in the client's own time zone. */
export function heard(at: string | null, zone: string, now = serverNow()): string {
  if (!at) return 'Never';
  const ms = Date.parse(at), seconds = Math.max(0, Math.round((now - ms) / 1000));
  if (seconds < 60) return `${seconds} s ago`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
  return `${parts(ms, zone, DATE)} ${clock(ms, zone)}`;
}

const MESSAGES: Record<string, string> = {
  wrong_details: 'Those details are not right. Check the code, email and password.',
  wrong_code: 'That code is not right. Wait for the next one and try again.',
  start_again: 'That took too long, or there were too many wrong codes. Please start again.',
  different: 'The two passwords are different.',
  last_administrator: 'This is the last working administrator, so the account must stay on.',
  own_account: 'Ask another administrator to reset your authenticator.',
  under_review: 'Your service is under review, so new accounts cannot be added. Everything else still works, including alarms.',
  email_taken: 'That email is already used, perhaps by a disabled account.',
  bad_request: 'Something entered here is not valid. Check each box and try again.',
  already_ended: 'This alarm has already ended.',
  not_found: 'That account was not found.',
  link_unreachable: 'PlateWatch did not answer, so the link stays off. Try again in a minute.',
  link_refused: 'PlateWatch does not accept the link yet, so it stays off. Ask CivicMAPS to finish connecting it.',
  link_not_set_up: 'Not linked. CivicMAPS can link your PlateWatch.',
  not_licensed: 'Not linked. CivicMAPS can link your PlateWatch.',
  no_connection: 'The server cannot be reached. Check your connection and try again.',
};
export function message(e: unknown): string {
  if (!(e instanceof ApiError)) return 'Something went wrong. Try again.';
  if (e.code === 'too_many_tries') return `Too many tries. Wait ${Math.ceil(Number(e.body.retryAfterSeconds ?? 60) / 60)} min and try again.`;
  if (e.code === 'number_taken') return `Officer number ${String(e.body.number ?? '')} is already used, perhaps by a disabled account.`.replace('  ', ' ');
  if (e.code === 'password_rule') return String(e.body.message);
  return MESSAGES[e.code] ?? 'The server had a problem. Try again.';
}
