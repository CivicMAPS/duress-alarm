import { Siren } from 'lucide-react';
import { useEffect, useState, useSyncExternalStore } from 'react';
import type { AlarmList, LiveData } from './api.ts';
import { siren } from './siren.ts';
import { Note, time } from './ui.tsx';

const SOUND_EVERY_MS = 2_000;

/** Above every page: a banner for each active alarm, and a sound until someone opens it. */
export function AlarmAlert({ live, zone, onAlarms, silenced, silence }: {
  live: LiveData<AlarmList>; zone: string; onAlarms: boolean; silenced: string[]; silence: () => void;
}) {
  const blocked = useSyncExternalStore(siren.subscribe, siren.blocked);
  const active = live.data?.alarms.filter((a) => !a.endedAt) ?? [];
  const link = live.data?.platewatch;
  const waiting = active.some((a) => !silenced.includes(a.id));
  useEffect(() => {
    if (!blocked) return;
    // Not pointerdown: this note would go, and the page move, before the click has landed.
    addEventListener('click', siren.unlock);
    addEventListener('keydown', siren.unlock);
    return () => { removeEventListener('click', siren.unlock); removeEventListener('keydown', siren.unlock); };
  }, [blocked]);
  useEffect(() => {
    if (!waiting || blocked) return;
    siren.sound();
    const timer = setInterval(siren.sound, SOUND_EVERY_MS);
    return () => clearInterval(timer);
  }, [waiting, blocked]);
  return (
    <div className="alerts">
      {onAlarms ? null : active.map((a) => (
        <div key={a.id} role="alert" className="code1">
          <Siren size={32} aria-hidden /><b>CODE 1</b><span className="g">{a.lastName} {a.number}. Raised {time(a.raisedAt, zone)}.</span>
          <button className="btn alt" onClick={() => { silence(); location.hash = '/alarms'; }}>Open alarm</button>
        </div>
      ))}
      {onAlarms && waiting ? <div className="stop"><button className="btn" onClick={silence}>Stop sound</button></div> : null}
      <div role="status">{blocked ? <Note tone="warn">Sound is off. A new alarm will be silent here. <button className="btn alt" onClick={siren.unlock}>Turn sound on</button></Note> : null}</div>
      <div role="status">{link?.late ? <Note tone="warn">PlateWatch is not answering. Alarms here work as usual, but may not show in PlateWatch. Tell dispatch by radio.</Note> : null}</div>
      <div role="status">{link?.unknown.length ? <Note tone="warn">PlateWatch has a Code 1 for officer {link.unknown.join(', ')}, who has no account here. Phones here will not sound for it.</Note> : null}</div>
      <div role="status">{!onAlarms && (live.problem || live.staleSince) ? <Note tone="warn">A new alarm may not show or sound here. The server cannot be reached.</Note> : null}</div>
    </div>
  );
}
