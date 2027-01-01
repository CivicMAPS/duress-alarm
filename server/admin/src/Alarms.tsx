import { Siren, Smartphone, Users } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Line } from './Account.tsx';
import { api, serverNow, type Alarm, type AlarmList, type LiveData } from './api.ts';
import { ApiError } from './api.ts';
import { ErrorNote, Field, Form, heard, message, Note, OUTCOME, Stale, StatusPill, time, when } from './ui.tsx';

const BY = { button: 'By SOS button', volume: 'By volume down, 3 presses', platewatch: 'In PlateWatch' };

export function Alarms({ live, zone }: { live: LiveData<AlarmList>; zone: string }) {
  const { data, problem, staleSince, readAt, reload } = live;
  // An alarm that ends while this page is open stays on it, to say how.
  const [seen, setSeen] = useState<string[]>([]);
  useEffect(() => {
    const active = data?.alarms.filter((a) => !a.endedAt).map((a) => a.id) ?? [];
    setSeen((s) => (active.every((id) => s.includes(id)) ? s : [...new Set([...s, ...active])]));
  }, [data]);
  const shown = data?.alarms.filter((a) => !a.endedAt || seen.includes(a.id));
  return (
    <>
      <h1>{shown?.some((a) => !a.endedAt) ? 'Active alarms' : 'Alarms'}</h1>
      <Stale since={staleSince} zone={zone} />
      {problem && !staleSince ? <ErrorNote>{message(new ApiError(problem))}</ErrorNote> : null}
      {shown?.length === 0 ? <p>No active alarms.</p> : null}
      {shown?.map((a) => (a.endedAt ? <Ended key={a.id} alarm={a} zone={zone} /> : <Active key={a.id} alarm={a} zone={zone} now={readAt} changed={reload} />))}
    </>
  );
}

const Ended = ({ alarm: a, zone }: { alarm: Alarm; zone: string }) => (
  <div role="status"><Note tone="ok"><b>This alarm has ended</b><br />{a.lastName} {a.number}. {OUTCOME[a.outcome!]}. Ended by {a.endedBy} at {time(a.endedAt!, zone)}.</Note></div>
);

function Active({ alarm: a, zone, now, changed }: { alarm: Alarm; zone: string; now: number; changed: () => Promise<void> }) {
  const [note, setNote] = useState('');
  const minutes = Math.max(0, Math.floor(((now || serverNow()) - Date.parse(a.raisedAt)) / 60_000));
  const count = a.responders.length;
  return (
    <section className="alarm" aria-label={`Alarm of ${a.lastName} ${a.number}`}>
      <div className="code1"><Siren size={32} aria-hidden /><b>CODE 1</b><span>{a.lastName} {a.number}. Active for {minutes} min.</span></div>
      <div className="card">
        <div>
          <Line icon={Siren} title={`Raised ${when(a.raisedAt, zone)}`} text={BY[a.raisedBy]} />
          <Line icon={Users} title={count ? `${count} responding` : 'No one responding'} text={a.responders.map((r) => `${r.lastName} ${r.number} at ${time(r.at, zone)}`).join(', ')} />
          {a.phone ? <Line icon={Smartphone} title="Officer's phone" text={`Last heard ${heard(a.phone.heardAt, zone, now || undefined)}`}><StatusPill status={a.phone.status} /></Line> : null}
        </div>
      </div>
      <div className="card">
        <h2>Close this alarm</h2>
        <p>Close it only when you have confirmed {a.lastName} is safe. Everyone is told it was closed by an administrator.</p>
        <Form button="Close alarm" submit={async () => {
          await api('POST', `alarms/${a.id}/close`, { note });
          await changed();
        }}>
          <Field label="How was the officer confirmed safe?" hint="Do not write an address or location" value={note} onChange={(e) => setNote(e.target.value)} required minLength={5} maxLength={500} autoComplete="off" />
        </Form>
      </div>
    </section>
  );
}
