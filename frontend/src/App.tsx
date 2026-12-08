import { LoginScreen } from '@/screens/LoginScreen';
import { LedgerScreen } from '@/screens/LedgerScreen';
import { useSession } from '@/state/session';

/**
 * Decide login vs. tela de lançamento. A tela autenticada só é montada depois do login:
 * é o que impede chamadas sem credencial (401) e garante que os dados carreguem já
 * autenticados. Duas colunas em telas grandes; empilhada no mobile.
 */
export default function App() {
  const { session, signIn, signOut } = useSession();

  if (session === 'logged-out') {
    return <LoginScreen onLoggedIn={signIn} />;
  }

  return <LedgerScreen onSignOut={signOut} />;
}
