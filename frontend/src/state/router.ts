import { routeFromPathname, type Route } from '@/routes';

/** Evento interno da navegação SPA (pushState/replaceState não disparam `popstate`). */
export const NAVIGATION_EVENT = 'ledgerlens:navigation';

export type AppLocation = {
  pathname: string;
  search: string;
  hash: string;
  route: Route;
};

export function currentLocation(): AppLocation {
  const { pathname, search, hash } = window.location;
  return { pathname, search, hash, route: routeFromPathname(pathname) };
}

/**
 * Navegação SPA pela History API, sem dependência de roteador. Recebe caminhos internos
 * (`/`, `/sobre`, `/app`); um destino externo cai no navegador para não prender o usuário.
 */
export function navigateTo(to: string, options: { replace?: boolean } = {}): void {
  const target = new URL(to, window.location.origin);
  if (target.origin !== window.location.origin) {
    window.location.assign(target.href);
    return;
  }
  const next = `${target.pathname}${target.search}${target.hash}`;
  if (options.replace) {
    window.history.replaceState(null, '', next);
  } else {
    window.history.pushState(null, '', next);
  }
  window.scrollTo(0, 0);
  window.dispatchEvent(new Event(NAVIGATION_EVENT));
}

/** Assina popstate + navegação interna. Devolve a função de limpeza. */
export function subscribeToLocation(listener: () => void): () => void {
  window.addEventListener('popstate', listener);
  window.addEventListener(NAVIGATION_EVENT, listener);
  return () => {
    window.removeEventListener('popstate', listener);
    window.removeEventListener(NAVIGATION_EVENT, listener);
  };
}
