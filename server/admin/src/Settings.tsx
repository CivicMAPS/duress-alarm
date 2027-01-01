import { User } from 'lucide-react';
import { useState } from 'react';
import { AdministratorPill, Line } from './Account.tsx';
import { ApiError, api, useLive, type Administrator, type Me, type Settings } from './api.ts';
import { Confirm, ErrorNote, Field, Form, message, Note, Stale } from './ui.tsx';

export function SettingsPage({ me }: { me: Me }) {
  const settings = useLive<Settings>('settings');
  const admins = useLive<{ rows: Administrator[] }>('administrators');
  const problem = settings.problem ?? admins.problem;
  if (!settings.data || !admins.data) return problem ? <ErrorNote>{message(new ApiError(problem))}</ErrorNote> : null;
  return (
    <>
      <h1>Settings</h1>
      <Stale since={settings.staleSince ?? admins.staleSince} zone={me.timeZone} />
      <Link settings={settings.data} saved={settings.reload} />
      <section className="card">
        <div className="bar"><h2 className="g">Administrators</h2><a className="btn alt" href="#/administrators/new">Add administrator</a></div>
        {admins.data.rows.map((a) => (
          <Line key={a.id} icon={User} title={a.name} text={a.email}>
            <AdministratorPill a={a} />
            {a.id === me.id ? <span className="you">You</span> : <a className="you" href={`#/administrators/${a.id}`} aria-label={`Manage ${a.email}`}>Manage</a>}
          </Line>
        ))}
      </section>
      <Recovery settings={settings.data} saved={settings.reload} />
      <Lowest settings={settings.data} saved={settings.reload} />
    </>
  );
}

function Link({ settings, saved }: { settings: Settings; saved: () => Promise<void> }) {
  const { setUp, on } = settings.platewatch;
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function turn() {
    setBusy(true);
    setError('');
    try {
      await api('PUT', 'platewatch', { on: !on });
      await saved();
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="card">
      <h2>PlateWatch</h2>
      <div className="li">
        <div><b id="link">Share Code 1 with PlateWatch</b><span className="muted" id="link-why">An alarm in either product appears in both. PlateWatch sees the officer's location only until the alarm ends.</span></div>
        <button role="switch" aria-checked={on} aria-labelledby="link" aria-describedby="link-why" aria-busy={busy} className="sw" disabled={!settings.licensedPlateWatch || !setUp} onClick={() => { if (!busy) void turn(); }} /><b className="state">{on ? 'On' : 'Off'}</b>
      </div>
      <ErrorNote>{error}</ErrorNote>
      {settings.licensedPlateWatch && setUp ? null : <Note tone="idle">{settings.licensedPlateWatch ? 'CivicMAPS has not connected your PlateWatch yet.' : 'The link needs a PlateWatch licence.'} Duress Alarm works fully without it.</Note>}
    </section>
  );
}

function Recovery({ settings, saved }: { settings: Settings; saved: () => Promise<void> }) {
  const [name, setName] = useState(settings.recoveryName ?? '');
  const [contact, setContact] = useState(settings.recoveryContact ?? '');
  const [done, setDone] = useState(false);
  return (
    <section className="card" data-auth>
      <h2>Recovery contact</h2>
      <p>If no administrator can sign in, CivicMAPS confirms the request with this person before helping. Choose someone who is not an administrator.</p>
      <Form button="Save contact" also={<span role="status">{done ? 'Saved' : ''}</span>} submit={async () => {
        await api('PUT', 'settings', { recoveryName: name, recoveryContact: contact });
        await saved();
        setDone(true);
      }}>
        <div className="cols">
          <Field label="Recovery contact name" value={name} onChange={(e) => { setName(e.target.value); setDone(false); }} required maxLength={100} autoComplete="off" />
          <Field label="Recovery contact email or phone" value={contact} onChange={(e) => { setContact(e.target.value); setDone(false); }} required maxLength={254} autoComplete="off" />
        </div>
      </Form>
    </section>
  );
}

function Lowest({ settings, saved }: { settings: Settings; saved: () => Promise<void> }) {
  const [version, setVersion] = useState(settings.minAppVersion);
  const [affected, setAffected] = useState(0);
  const [done, setDone] = useState(false);
  async function save() {
    await api('PUT', 'settings', { minAppVersion: version });
    await saved();
    setDone(true);
  }
  return (
    <section className="card">
      <h2>App version</h2>
      <Form button="Save version" also={<span role="status">{done ? 'Saved' : ''}</span>} submit={async () => {
        const { count } = await api<{ count: number }>('GET', `phones/below?version=${encodeURIComponent(version)}`);
        if (count) setAffected(count);
        else await save();
      }}>
        <Field label="Lowest version allowed" hint="Older phones show Not ready. They still send and receive alarms." className="mono short" value={version} onChange={(e) => { setVersion(e.target.value); setDone(false); }} required pattern="\d{1,4}\.\d{1,4}\.\d{1,4}" title="Three numbers, such as 1.2.0" autoComplete="off" />
      </Form>
      {affected ? (
        <Confirm title="Raise the lowest version?" action="Save version" close={() => setAffected(0)} yes={save}>
          {affected} signed-on {affected === 1 ? 'phone' : 'phones'} will show Not ready until updated.
        </Confirm>
      ) : null}
    </section>
  );
}
