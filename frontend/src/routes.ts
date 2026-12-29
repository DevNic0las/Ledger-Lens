/** Rotas da aplicação. A URL é a fonte da verdade; o router só traduz pathname em rota. */
export type Route = 'home' | 'about' | 'app' | 'not-found';

/** Link dos botões de demo: /app com o parâmetro que pede entrada direta. */
export const DEMO_ENTRY_PATH = '/app?demo=1';

/**
 * Normaliza barras finais e reconhece as rotas conhecidas. Qualquer outro caminho vira
 * `not-found` em vez de abrir a home em silêncio, para um link errado ficar visível.
 */
export function routeFromPathname(pathname: string): Route {
  const normalized = pathname.replace(/\/+$/, '') || '/';
  if (normalized === '/' || normalized === '/index.html') {
    return 'home';
  }
  if (normalized === '/sobre') {
    return 'about';
  }
  if (normalized === '/app') {
    return 'app';
  }
  return 'not-found';
}

/** `true` quando a URL de /app pede entrada direta como visitante (`?demo=1`). */
export function isDemoEntry(search: string): boolean {
  return new URLSearchParams(search).get('demo') === '1';
}

const TITLES: Record<Route, string> = {
  home: 'LedgerLens: ledger de partidas dobradas',
  about: 'Sobre o LedgerLens',
  app: 'Demo do LedgerLens',
  'not-found': 'Página não encontrada | LedgerLens',
};

const DESCRIPTIONS: Record<Route, string> = {
  home: 'O LedgerLens registra lançamentos com débito e crédito, calcula o saldo pelos lançamentos e sugere a conta a partir da descrição. Projeto de demonstração com código no GitHub.',
  about: 'Arquitetura, decisões e limitações do LedgerLens, um ledger de partidas dobradas com API REST e interface em React.',
  app: 'Acesso à demo do LedgerLens: lançamentos, sugestão de conta, saldo derivado e extrato.',
  'not-found': 'A página não existe. Volte ao início ou abra a demo do LedgerLens.',
};

export function titleForRoute(route: Route): string {
  return TITLES[route];
}

export function descriptionForRoute(route: Route): string {
  return DESCRIPTIONS[route];
}
