import { useState } from 'react';
import { ApiError, api, type Me } from './api.ts';
import { Field, Form, Note, TemporaryPassword } from './ui.tsx';

export function AddAccount({ role, me }: { role: 'officer' | 'administrator'; me: Me }) {
  const officer = role === 'officer';
  const [name, setName] = useState('');
  const [number, setNumber] = useState('');
  const [email, setEmail] = useState('');
  // Kept only here, so leaving the page forgets it.
  const [password, setPassword] = useState('');
  const back = officer ? '#/officers' : '#/settings';
  if (password) {
    return (
      <>
        <h1>{officer ? 'Officer added' : 'Administrator added'}</h1>
        <TemporaryPassword password={password} name={officer ? name.toUpperCase() : name} />
        <div className="bar"><a className="btn" href={back}>Done</a></div>
      </>
    );
  }
  async function create() {
    const body = officer ? { role, lastName: name, number, email } : { role, lastName: name.trim().split(' ').at(-1), displayName: name, email };
    setPassword((await api<{ temporaryPassword: string }>('POST', 'accounts', body).catch((e: unknown) => {
      if (e instanceof ApiError && e.code === 'number_taken') throw new ApiError('number_taken', { number });
      throw e;
    })).temporaryPassword);
  }
  return (
    <>
      <h1>{officer ? 'Add officer' : 'Add administrator'}</h1>
      {me.underReview ? <Note tone="warn">Your service is under review, so new accounts cannot be added. Everything else still works, including alarms.</Note> : null}
      <div className="card narrow" data-auth={officer ? undefined : true}>
        <Form button="Create account" submit={create} also={<a className="btn alt" href={back}>Cancel</a>}>
          <Field label={officer ? 'Last name' : 'Name'} value={name} onChange={(e) => setName(e.target.value)} required maxLength={60} autoComplete="off" />
          {officer ? <Field label="Officer number" className="mono" hint="Letters, digits and hyphens, up to 12." value={number} onChange={(e) => setNumber(e.target.value)} required maxLength={12} pattern="[A-Za-z0-9\-]+" autoComplete="off" /> : null}
          <Field label="Work email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required maxLength={254} autoComplete="off" />
        </Form>
      </div>
      <Note tone="wait">{officer ? 'Only officers can send and receive alarms. Administrators manage accounts.' : 'Administrators manage accounts and settings. They do not receive alarms.'}</Note>
    </>
  );
}
