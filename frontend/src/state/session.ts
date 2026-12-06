import { useEffect, useState } from 'react';
import {
  clearCredentials,
  hasCredentials,
  setCredentials,
  setUnauthorizedHandler,
} from '@/api';
import { LoginScreen } from '@/screens/LoginScreen';

type Session = 'checking' | 'logged-out' | 'logged-in';

/**
 * Decide entre login e app por estado em memória — sem roteador, sem persistência.
 * Recarregar a aba sempre volta ao login: as credenciais só existem no JavaScript vivo.
 */
export function useSession(): {
  session: Session;
  signIn: (username: string, password: string) => void;
  signOut: () => void;
} {
  const [session, setSession] = useState<Session>(hasCredentials() ? 'logged-in' : 'logged-out');

  useEffect(() => {
    // Qualquer 401 depois do login (credencial revogada, backend reiniciado) desloga.
    setUnauthorizedHandler(() => setSession('logged-out'));
    return () => setUnauthorizedHandler(null);
  }, []);

  function signIn(username: string, password: string) {
    setCredentials({ username, password });
    setSession('logged-in');
  }

  function signOut() {
    clearCredentials();
    setSession('logged-out');
  }

  return { session, signIn, signOut };
}
