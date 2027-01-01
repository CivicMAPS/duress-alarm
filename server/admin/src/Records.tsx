import { Lock } from 'lucide-react';
import { useState } from 'react';
import { ApiError, useLive, type RecordList } from './api.ts';
import { ErrorNote, message, OUTCOME, Pager, Pill, Stale, time, when } from './ui.tsx';

export function Records({ zone }: { zone: string }) {
  const [page, setPage] = useState(1);
  const { data, problem, staleSince, shown } = useLive<RecordList>(`records?page=${page}`, true);
  return (
    <>
      <div className="bar"><h1 className="g">Records</h1><Pill tone="idle" icon={Lock}>READ ONLY</Pill></div>
      <Stale since={staleSince} zone={zone} />
      {problem && !staleSince ? <ErrorNote>{message(new ApiError(problem))}</ErrorNote> : null}
      {data && data.rows.length === 0 ? <p>No alarms have ended yet.</p> : null}
      {data?.rows.length ? (
        <>
          <table>
            <thead><tr><th>Raised</th><th>Officer</th><th>Ended</th><th>Outcome</th><th>Ended by</th><th>Responders</th></tr></thead>
            <tbody>
              {data.rows.map((r) => (
                <tr key={r.id}>
                  <td className="mono">{when(r.raisedAt, zone)}</td><td>{r.lastName} <span className="mono">{r.number}</span></td><td className="mono">{time(r.endedAt, zone)}</td>
                  <td>{OUTCOME[r.outcome]}{r.note ? <div className="muted">{r.note}</div> : null}</td><td>{r.endedBy}</td><td>{r.responders}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={page} shown={Number(shown?.split('=')[1])} rows={data.rows.length} total={data.total} go={setPage} />
        </>
      ) : null}
    </>
  );
}
