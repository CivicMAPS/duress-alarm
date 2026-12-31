import QRCode from 'qrcode';
import { useEffect, useState } from 'react';
import { ApiError, api } from './api.ts';
import { ErrorNote, Field, Form, message, Note } from './ui.tsx';

type Step = 'details' | 'password' | 'enrol' | 'code';

export function SignIn({ notice, done }: { notice: string; done: () => Promise<void> }) {
  const [step, setStep] = useState<Step>('details');
  const [challenge, setChallenge] = useState('');
  const [again, setAgain] = useState('');

  /** An attempt that has ended goes back to the first step. */
  const attempt = (work: (form: Record<string, string>) => Promise<void>) => async (form: Record<string, string>) => {
    try {
      await work(form);
    } catch (e) {
      if (!(e instanceof ApiError) || e.code !== 'start_again') throw e;
      setAgain(message(e));
      setStep('details');
    }
  };
  const verify = attempt(async ({ totp }) => {
    await api('POST', 'verify', { challenge, totp });
    await done();
  });

  return (
    <main className="gate" data-auth>
      <div className="brand">Civic<em>MAPS</em> <span>Duress Alarm</span></div>
      <div className="card">
        {step === 'details' && <Details key="details" notice={again || notice} submit={async (form) => {
          const r = await api<{ challenge: string; next: Step }>('POST', 'sign-in', form);
          setAgain('');
          setChallenge(r.challenge);
          setStep(r.next);
        }} />}
        {step === 'password' && <NewPassword submit={attempt(async ({ newPassword }) => setStep((await api<{ next: Step }>('POST', 'new-password', { challenge, newPassword })).next))} />}
        {step === 'enrol' && <Enrol challenge={challenge} submit={verify} />}
        {step === 'code' && (
          <Steps title="Enter your code" text="Open your authenticator app.">
            <Code button="Sign in" submit={verify} />
            <span className="muted">Lost your phone? Ask another administrator to reset your authenticator, or ask your recovery contact.</span>
          </Steps>
        )}
      </div>
    </main>
  );
}

const Steps = ({ title, text, children }: { title: string; text: string; children: React.ReactNode }) =>
  <><div><h1>{title}</h1><span className="muted">{text}</span></div>{children}</>;

type Submit = (form: Record<string, string>) => Promise<void>;

function Details({ notice, submit }: { notice: string; submit: Submit }) {
  const [code, setCode] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  return (
    <Steps title="Administrator sign-in" text="For people who manage officer accounts.">
      <div role="status">{notice ? <Note tone="wait">{notice}</Note> : null}</div>
      <Form button="Continue" submit={() => submit({ code, email, password })}>
        <Field label="Organisation code" value={code} onChange={(e) => setCode(e.target.value)} required maxLength={40} autoComplete="organization" autoCapitalize="characters" spellCheck={false} />
        <Field label="Email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required maxLength={254} autoComplete="username" />
        <Field label="Password" type="password" value={password} onChange={(e) => setPassword(e.target.value)} required maxLength={256} autoComplete="current-password" />
      </Form>
    </Steps>
  );
}

function NewPassword({ submit }: { submit: Submit }) {
  const [one, setOne] = useState('');
  const [two, setTwo] = useState('');
  return (
    <Steps title="Choose a new password" text="Your temporary password works only once.">
      <Form button="Save and continue" submit={async () => {
        if (one !== two) throw new ApiError('different');
        await submit({ newPassword: one });
      }}>
        <Field label="New password" hint="At least 12 characters. Four plain words work well." type="password" value={one} onChange={(e) => setOne(e.target.value)} required autoComplete="new-password" />
        <Field label="New password again" type="password" value={two} onChange={(e) => setTwo(e.target.value)} required autoComplete="new-password" />
      </Form>
    </Steps>
  );
}

function Enrol({ challenge, submit }: { challenge: string; submit: Submit }) {
  const [uri, setUri] = useState('');
  const [error, setError] = useState('');
  useEffect(() => {
    api<{ otpauthUri: string }>('POST', 'enrol', { challenge }).then((r) => setUri(r.otpauthUri), (e) => setError(message(e)));
  }, [challenge]);
  const secret = uri ? new URL(uri).searchParams.get('secret')! : '';
  return (
    <Steps title="Set up your authenticator" text="Scan this with an authenticator app, then enter the code it shows.">
      <ErrorNote>{error}</ErrorNote>
      {uri ? <><Square text={uri} /><details><summary>Cannot scan it?</summary>Enter this key in the app:<div className="secret mono" data-testid="secret">{secret.match(/.{1,4}/g)!.join(' ')}</div></details></> : null}
      <Code button="Finish and sign in" submit={submit} />
    </Steps>
  );
}

/** Drawn here, in the browser, so the secret goes nowhere else. */
function Square({ text }: { text: string }) {
  const { size, data } = QRCode.create(text, { errorCorrectionLevel: 'M' }).modules;
  const path = Array.from(data, (dark, i) => (dark ? `M${i % size} ${Math.floor(i / size)}h1v1h-1z` : '')).join('');
  return <svg className="qr" role="img" aria-label="Code to scan" viewBox={`-4 -4 ${size + 8} ${size + 8}`} shapeRendering="crispEdges"><path d={path} /></svg>;
}

function Code({ button, submit }: { button: string; submit: Submit }) {
  const [totp, setTotp] = useState('');
  return (
    <Form button={button} submit={async () => { try { await submit({ totp }); } finally { setTotp(''); } }}>
      <Field label="6-digit code" className="mono code" value={totp} onChange={(e) => setTotp(e.target.value)} required inputMode="numeric" autoComplete="one-time-code" pattern="[0-9 ]{6,7}" title="6 digits" />
    </Form>
  );
}
