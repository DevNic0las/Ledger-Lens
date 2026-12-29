import { useCallback, useEffect, useState } from 'react';
import {
  clearCredentials,
  hasCredentials,
  setCredentials,
  setUnauthorizedHandler,
} from '@/api';

type Session = 'checking' | 'logged-out' | 'logged-in';

/**
 * Decide entre login e app por estado em memória, sem persistência. A rota (`/app`) diz
 * que é a área autenticada; a sessão decide se mostra login ou a tela de lançamento.
 * A credencial manual só existe no JavaScript vivo: recarregar a aba volta ao login. A
 * entrada direta da demo (`/app?demo=1`) só define a sessão depois que a API valida a
 * credencial pública do build. Um 401 em qualquer chamada depois do login (credencial
 * revogada, backend reiniciado) derruba a sessão pelo handler registrado em `api.ts`.
 */
export function useSession(): {
  session: Session;
  signIn: (username: string, password: string) => void;
  signOut: () => void;
} {
  const [session, setSession] = useState<Session>(hasCredentials() ? 'logged-in' : 'logged-out');

  useEffect(() => {
    setUnauthorizedHandler(() => setSession('logged-out'));
    return () => setUnauthorizedHandler(null);
  }, []);

  const signIn = useCallback((username: string, password: string) => {
    setCredentials({ username, password });
    setSession('logged-in');
  }, []);

  const signOut = useCallback(() => {
    clearCredentials();
    setSession('logged-out');
  }, []);

  return { session, signIn, signOut };
}
