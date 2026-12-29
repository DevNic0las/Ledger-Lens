import { useCallback, useEffect, useRef } from 'react';
import AboutScreen from '@/screens/AboutScreen';
import DemoEntryScreen from '@/screens/DemoEntryScreen';
import HomeScreen from '@/screens/HomeScreen';
import NotFoundScreen from '@/screens/NotFoundScreen';
import { LoginScreen } from '@/screens/LoginScreen';
import { LedgerScreen } from '@/screens/LedgerScreen';
import { descriptionForRoute, isDemoEntry, titleForRoute } from '@/routes';
import { demoAccessFromEnv } from '@/state/demoAccess';
import { navigateTo } from '@/state/router';
import { useRoute } from '@/state/useRoute';
import { useSession } from '@/state/session';

const DEMO = demoAccessFromEnv(import.meta.env);

/**
 * Decide a rota pela URL (home, sobre, app ou 404). Em `/app`, a sessão decide entre login e
 * lançamento. Com `?demo=1`, a entrada da demo valida API e credencial antes de mostrar o
 * app; o formulário de login nunca aparece nesse fluxo.
 */
export default function App() {
  const { route, search } = useRoute();
  const { session, signIn, signOut } = useSession();
  const viewKey = `${route}:${session}`;
  const previousView = useRef(viewKey);
  const demoEntry = route === 'app' && isDemoEntry(search);

  useEffect(() => {
    document.title = titleForRoute(route);
    const meta = document.querySelector<HTMLMetaElement>('meta[name="description"]');
    if (meta !== null) {
      meta.content = descriptionForRoute(route);
    }
  }, [route]);

  useEffect(() => {
    // Troca de rota ou de sessão: o foco vai para o <main> da nova tela. Só a montagem
    // inicial fica sem foco programático.
    if (previousView.current === viewKey) {
      return;
    }
    previousView.current = viewKey;
    document.getElementById('main-content')?.focus({ preventScroll: true });
  }, [viewKey]);

  const handleDemoReady = useCallback(() => {
    signIn(DEMO.username, DEMO.password);
  }, [signIn]);

  function handleSignOut() {
    signOut();
    navigateTo('/app', { replace: true });
  }

  if (route === 'home') {
    return <HomeScreen />;
  }
  if (route === 'about') {
    return <AboutScreen />;
  }
  if (route === 'app') {
    if (demoEntry) {
      if (session === 'logged-in') {
        return <LedgerScreen onSignOut={handleSignOut} />;
      }
      return <DemoEntryScreen access={DEMO} onReady={handleDemoReady} />;
    }
    if (session === 'logged-out') {
      return <LoginScreen onLoggedIn={signIn} />;
    }
    return <LedgerScreen onSignOut={handleSignOut} />;
  }
  return <NotFoundScreen />;
}
