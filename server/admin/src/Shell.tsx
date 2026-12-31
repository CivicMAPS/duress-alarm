import { Settings as Gear, Users } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, type Me } from './api.ts';
import { AddAccount } from './AddAccount.tsx';
import { AdministratorPage, OfficerPage } from './Account.tsx';
import { Officers } from './Officers.tsx';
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
  const officers = area !== 'settings' && area !== 'administrators';
  const zone = me.timeZone;
  const page = area === 'settings' ? <SettingsPage me={me} />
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
    <div className="pc">
      <header className="side">
        <div className="brand">Civic<em>MAPS</em></div>
        <div className="product">Duress Alarm</div>
        <nav aria-label="Main">
          <a href="#/officers" aria-current={officers ? 'page' : undefined}><Users size={20} aria-hidden />Officers</a>
          <a href="#/settings" aria-current={officers ? undefined : 'page'}><Gear size={20} aria-hidden />Settings</a>
        </nav>
        <div className="who"><b>{me.clientName.toUpperCase()}</b>{me.name}, administrator<button onClick={signOut}>Sign out</button></div>
      </header>
      <main className="main"><ErrorNote>{error}</ErrorNote>{page}</main>
    </div>
  );
}
