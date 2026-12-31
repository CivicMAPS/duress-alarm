import { Plus } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useLive, type Administrator, type PhoneList, type PhoneRow, type Settings, type Status } from './api.ts';
import { ErrorNote, Field, heard, message, Note, problemText, Stale, StatusPill } from './ui.tsx';
import { ApiError } from './api.ts';

function phoneText(p: PhoneRow): string {
  if (p.status === 'ready') return 'All checks passed';
  if (p.status === 'not_heard') return 'May miss alarms';
  if (p.status === 'signed_off') return 'Not checked';
  if (p.status === 'disabled') return 'Cannot sign on';
  return problemText(p.problems[0] ?? '') + (p.problems.length > 1 ? `, and ${p.problems.length - 1} more` : '');
}

const SIZE = 25;

export function Officers({ zone }: { zone: string }) {
  const [typed, setTyped] = useState('');
  const [query, setQuery] = useState({ search: '', page: 1 });
  useEffect(() => {
    const t = setTimeout(() => setQuery((q) => (q.search === typed ? q : { search: typed, page: 1 })), 250);
    return () => clearTimeout(t);
  }, [typed]);
  const live = useLive<PhoneList>(`phones?${new URLSearchParams({ search: query.search, page: String(query.page) })}`);
  // Keep the last answer on screen while the next page loads.
  const [shown, setShown] = useState<PhoneList>();
  useEffect(() => { if (live.data) setShown(live.data); }, [live.data]);
  const list = live.data ?? shown;
  const first = (query.page - 1) * SIZE + 1;
  return (
    <>
      <div className="bar"><h1 className="g">Officers</h1><a className="btn" href="#/officers/new"><Plus size={22} aria-hidden />Add officer</a></div>
      <FinishSetup />
      <Stale since={live.staleSince} zone={zone} />
      {live.problem && !live.staleSince ? <ErrorNote>{message(new ApiError(live.problem))}</ErrorNote> : null}
      <div className="bar">
        {list ? (Object.keys(list.counts) as Status[]).filter((s) => list.counts[s]).map((s) => <StatusPill key={s} status={s} count={list.counts[s]} />) : null}
        <div className="g" />
        <div className="search"><Field label="Search by name or number" type="search" value={typed} onChange={(e) => setTyped(e.target.value)} maxLength={60} /></div>
      </div>
      {list ? (
        <>
          <table>
            <thead><tr><th>Officer</th><th>Number</th><th>Status</th><th>Phone</th><th>Last heard</th><th>App</th><th><span className="hidden">Manage</span></th></tr></thead>
            <tbody>
              {list.rows.map((p) => (
                <tr key={p.id}>
                  <td>{p.lastName}</td><td className="mono">{p.number}</td><td><StatusPill status={p.status} /></td><td>{phoneText(p)}</td>
                  <td>{heard(p.heardAt, zone, live.readAt || undefined)}</td><td className="mono">{p.appVersion ?? 'None'}</td>
                  <td><a href={`#/officers/${p.id}`} aria-label={`Manage ${p.lastName} ${p.number}`}>Manage</a></td>
                </tr>
              ))}
            </tbody>
          </table>
          {list.rows.length === 0 ? <p>{query.search ? 'No officers match.' : 'No officers yet. Add the first one.'}</p> : (
            <div className="bar">
              <span className="muted g" role="status">{first} to {first + list.rows.length - 1} of {list.total}</span>
              <button className="btn alt" disabled={query.page === 1} onClick={() => setQuery({ ...query, page: query.page - 1 })}>Previous</button>
              <button className="btn alt" disabled={query.page * SIZE >= list.total} onClick={() => setQuery({ ...query, page: query.page + 1 })}>Next</button>
            </div>
          )}
        </>
      ) : null}
    </>
  );
}

/** One administrator, or no recovery contact, means nobody can help if they lose their way in. */
function FinishSetup() {
  const admins = useLive<{ rows: Administrator[] }>('administrators').data;
  const settings = useLive<Settings>('settings').data;
  if (!admins || !settings) return null;
  const few = admins.rows.filter((a) => a.signInSetUp && !a.disabled).length < 2;
  const none = !settings.recoveryName || !settings.recoveryContact;
  if (!few && !none) return null;
  const need = [few && 'a second administrator who has signed in', none && 'a recovery contact'].filter(Boolean).join(' and ');
  return <Note tone="warn"><b>Finish setting up</b><br />Add {need} in Settings. Without this, nobody can restore access if you cannot sign in.</Note>;
}
