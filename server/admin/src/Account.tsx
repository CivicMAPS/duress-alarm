import { CircleCheck, KeyRound, Lock, LogOut, Shield, TriangleAlert, type LucideIcon } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { ApiError, api, useLive, type Administrator, type Me, type Phone } from './api.ts';
import { Confirm, ErrorNote, Field, Form, heard, message, Pill, problemText, Stale, StatusPill, TemporaryPassword } from './ui.tsx';

export function Line({ icon: Icon, title, text, children }: { icon: LucideIcon; title: ReactNode; text: ReactNode; children?: ReactNode }) {
  return <div className="li"><Icon size={24} aria-hidden /><div><b>{title}</b><span className="muted">{text}</span></div>{children}</div>;
}

const CHECKS = 8;

export function OfficerPage({ id, zone }: { id: string; zone: string }) {
  const { data: p, problem, staleSince, readAt, reload } = useLive<Phone>(`phones/${id}`);
  if (!p) return problem ? <ErrorNote>{message(new ApiError(problem))}</ErrorNote> : null;
  const settingsOff = p.problems.filter((k) => k !== 'appVersion').length;
  const last = `Last heard ${heard(p.heardAt, zone, readAt)}`;
  return (
    <>
      <a href="#/officers">Back to the list</a>
      <div className="bar"><h1 className="g">{p.lastName} <span className="mono">{p.number}</span></h1><StatusPill status={p.status} /></div>
      <Stale since={staleSince} zone={zone} />
      <section className="card">
        <h2>Phone</h2>
        {p.status === 'disabled' ? <Line icon={Lock} title="This officer cannot sign on" text={last} /> : null}
        {p.status === 'signed_off' ? <Line icon={LogOut} title="Not signed on" text="This phone does not send or receive alarms." /> : null}
        {p.status === 'not_heard' ? <Line icon={TriangleAlert} title="This phone may miss alarms" text={`${last}. It may be off, out of range or closed.`} /> : null}
        {p.problems.map((k) => <Line key={k} icon={TriangleAlert} title={problemText(k)} text="The officer's phone shows how to fix it"><Pill tone="warn" icon={TriangleAlert}>FIX NEEDED</Pill></Line>)}
        {['ready', 'not_ready'].includes(p.status) && settingsOff < CHECKS ? (
          <Line icon={CircleCheck} title={settingsOff ? `${CHECKS - settingsOff} other checks passed` : `All ${CHECKS} checks passed`} text={last}><Pill tone="ok">OK</Pill></Line>
        ) : null}
      </section>
      <Details phone={p} saved={reload} />
      <Actions id={id} name={p.lastName} disabled={p.disabled} officer changed={reload} />
    </>
  );
}

function Details({ phone, saved }: { phone: Phone; saved: () => Promise<void> }) {
  const [lastName, setLastName] = useState(phone.lastName);
  const [number, setNumber] = useState(phone.number);
  const [email, setEmail] = useState(phone.email);
  const [done, setDone] = useState(false);
  const edit = (set: (v: string) => void) => (e: { target: { value: string } }) => { set(e.target.value); setDone(false); };
  return (
    <section className="card">
      <h2>Details</h2>
      <Form button="Save details" also={<span role="status">{done ? 'Saved' : ''}</span>} submit={async () => {
        await api('PATCH', `accounts/${phone.id}`, { lastName, number, email });
        await saved();
        setDone(true);
      }}>
        <div className="cols">
          <Field label="Last name" value={lastName} onChange={edit(setLastName)} required maxLength={60} autoComplete="off" />
          <Field label="Officer number" className="mono" value={number} onChange={edit(setNumber)} required maxLength={12} pattern="[A-Za-z0-9\-]+" autoComplete="off" />
          <Field label="Work email" type="email" value={email} onChange={edit(setEmail)} required maxLength={254} autoComplete="off" />
        </div>
      </Form>
    </section>
  );
}

type Asked = 'password' | 'authenticator' | 'disable';

function Actions({ id, name, disabled, officer = false, changed }: { id: string; name: string; disabled: boolean; officer?: boolean; changed: () => Promise<void> }) {
  const [asked, setAsked] = useState<Asked>();
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const close = () => setAsked(undefined);
  const stops = officer ? 'Their phone signs off, and will not receive alarms until they sign on again.' : 'They are signed out of this page.';
  async function enable() {
    setError('');
    try {
      await api('PATCH', `accounts/${id}`, { disabled: false });
      await changed();
    } catch (e) {
      setError(message(e));
    }
  }
  return (
    <section className="card">
      <h2>Account</h2>
      <ErrorNote>{error}</ErrorNote>
      {password ? <TemporaryPassword password={password} name={name} /> : null}
      <Line icon={KeyRound} title="Forgotten password" text={`Gives ${name} a new temporary password. ${stops}`}><button className="btn alt" onClick={() => setAsked('password')}>Reset password</button></Line>
      {officer ? null : <Line icon={Shield} title="Lost authenticator" text={`${name} sets up a new one at next sign-in.`}><button className="btn alt" onClick={() => setAsked('authenticator')}>Reset authenticator</button></Line>}
      {disabled
        ? <Line icon={Lock} title="This account is off" text={`${name} can sign in again once it is on.`}><button className="btn alt" onClick={enable}>Enable account</button></Line>
        : <Line icon={Lock} title="No longer needed" text="The account and its records are kept, and it can be turned on again."><button className="btn alt" onClick={() => setAsked('disable')}>Disable account</button></Line>}
      {asked === 'password' ? (
        <Confirm title={`Reset the password for ${name}?`} action="Reset password" close={close} yes={async () => {
          setPassword((await api<{ temporaryPassword: string }>('POST', `accounts/${id}/reset-password`)).temporaryPassword);
          await changed();
        }}>{stops}</Confirm>
      ) : null}
      {asked === 'authenticator' ? (
        <Confirm title={`Reset the authenticator for ${name}?`} action="Reset authenticator" close={close} yes={async () => {
          await api('POST', `accounts/${id}/reset-authenticator`);
          await changed();
        }}>First make sure it is really {name} asking, by phone or in person. {stops}</Confirm>
      ) : null}
      {asked === 'disable' ? (
        <Confirm title={`Disable the account for ${name}?`} action="Disable account" close={close} yes={async () => {
          await api('PATCH', `accounts/${id}`, { disabled: true });
          setPassword('');
          await changed();
        }}>{stops.replace('until they sign on again', 'while the account is off')}</Confirm>
      ) : null}
    </section>
  );
}

export function AdministratorPage({ id, me }: { id: string; me: Me }) {
  const { data, problem, staleSince, reload } = useLive<{ rows: Administrator[] }>('administrators');
  if (!data) return problem ? <ErrorNote>{message(new ApiError(problem))}</ErrorNote> : null;
  const a = data.rows.find((x) => x.id === id);
  if (!a) return <ErrorNote>{message(new ApiError('not_found'))}</ErrorNote>;
  return (
    <>
      <a href="#/settings">Back to all administrators</a>
      <div className="bar"><h1 className="g">{a.name}</h1><AdministratorPill a={a} /></div>
      <Stale since={staleSince} zone={me.timeZone} />
      <p>{a.email}</p>
      <Actions id={id} name={a.name} disabled={a.disabled} changed={reload} />
    </>
  );
}

export const AdministratorPill = ({ a }: { a: Administrator }) =>
  a.disabled ? <StatusPill status="disabled" /> : a.signInSetUp ? <Pill tone="ok">SIGN-IN SET UP</Pill> : <Pill tone="warn" icon={TriangleAlert}>SIGN-IN NOT SET UP</Pill>;
