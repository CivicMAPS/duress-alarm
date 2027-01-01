import { FileText, Settings as Gear, Siren, Users } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, useLive, type Alarm, type Me } from './api.ts';
import { AddAccount } from './AddAccount.tsx';
import { AdministratorPage, OfficerPage } from './Account.tsx';
import { AlarmAlert } from './AlarmAlert.tsx';
import { Alarms } from './Alarms.tsx';
import { Officers } from './Officers.tsx';
import { Records } from './Records.tsx';
import { SettingsPage } from './Settings.tsx';
import { ErrorNote, message } from './ui.tsx';

function useRoute(): string[] {
  const read = () => location.hash.replace(/^#\/?/, '').split('/');
  const [route, setRoute] = useState(read);
  useEffect(() => {
    const changed = () => { setRoute(read()); scrollTo(0, 0); };
    addEventListener('hashchange', changed);
    return () => removeEventListener('hashchange', changed);
  }, []);
  return route;
}

export function Shell({ me, signedOut }: { me: Me; signedOut: () => void }) {
  const [area, id] = useRoute();
  const [error, setError] = useState('');
  const on = area === 'administrators' ? 'settings' : ['alarms', 'records', 'settings'].includes(area!) ? area : 'officers';
  // Read on every page, also in the background, so that an alarm always shows and sounds.
  const alarms = useLive<{ alarms: Alarm[] }>('alarms', false, true);
  const current = alarms.data?.alarms.filter((a) => !a.endedAt).map((a) => a.id) ?? [];
  const active = current.length;
  const [silenced, setSilenced] = useState<string[]>([]);
  const silence = () => setSilenced(current);
  const zone = me.timeZone;
  const page = area === 'alarms' ? <Alarms live={alarms} zone={zone} />
    : area === 'records' ? <Records zone={zone} />
    : area === 'settings' ? <SettingsPage me={me} />
    : area === 'administrators' && id === 'new' ? <AddAccount key="administrator" role="administrator" me={me} />
    : area === 'administrators' && id ? <AdministratorPage key={id} id={id} me={me} />
    : area === 'officers' && id === 'new' ? <AddAccount key="officer" role="officer" me={me} />
    : area === 'officers' && id ? <OfficerPage key={id} id={id} zone={zone} />
    : <Officers zone={zone} />;
  async function signOut() {
    try {
      await api('POST', 'sign-out', {});
      signedOut();
    } catch (e) {
      setError(message(e));
    }
  }
  return (
    <>
    <AlarmAlert live={alarms} zone={zone} onAlarms={area === 'alarms'} silenced={silenced} silence={silence} />
    <div className="pc">
      <header className="side">
        <div className="brand">Civic<em>MAPS</em></div>
        <div className="product">Duress Alarm</div>
        <nav aria-label="Main">
          {([['alarms', Siren, 'Alarms'], ['officers', Users, 'Officers'], ['records', FileText, 'Records'], ['settings', Gear, 'Settings']] as const).map(([area, Icon, name]) => (
            <a key={area} href={`#/${area}`} aria-current={on === area ? 'page' : undefined} onClick={area === 'alarms' ? silence : undefined}><Icon size={20} aria-hidden />{name}{area === 'alarms' && active ? <span className="count">{active}</span> : null}</a>
          ))}
        </nav>
        <div className="who"><b>{me.clientName.toUpperCase()}</b>{me.name}, administrator<button onClick={signOut}>Sign out</button></div>
      </header>
      <main className="main"><ErrorNote>{error}</ErrorNote>{page}</main>
    </div>
    </>
  );
}
