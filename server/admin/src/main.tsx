import '../../../docs/design/civicmaps-tokens.css';
import './admin.css';
import { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ApiError, api, onSignedOut, type Me } from './api.ts';
import { Shell } from './Shell.tsx';
import { SignIn } from './SignIn.tsx';
import { ErrorNote, message } from './ui.tsx';

function App() {
  const [me, setMe] = useState<Me | null>();
  const [notice, setNotice] = useState('');
  const [problem, setProblem] = useState('');
  const load = async () => {
    setProblem('');
    try {
      setMe(await api<Me>('GET', 'me'));
      setNotice('');
    } catch (e) {
      if (!(e instanceof ApiError) || !['signed_out', 'not_signed_in'].includes(e.code)) setProblem(message(e));
    }
  };
  useEffect(() => {
    onSignedOut((code) => {
      setMe(null);
      if (code === 'signed_out') setNotice('You were signed out. Sign in again to continue.');
    });
    void load();
  }, []);
  if (problem) return <main className="gate"><div className="card"><ErrorNote>{problem}</ErrorNote><button className="btn" onClick={load}>Try again</button></div></main>;
  if (me === undefined) return null;
  if (!me) return <SignIn notice={notice} done={load} />;
  return <Shell me={me} signedOut={() => { setNotice(''); setMe(null); location.hash = ''; }} />;
}

createRoot(document.getElementById('root')!).render(<App />);
