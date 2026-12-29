import { afterEach, describe, expect, it, vi } from 'vitest';
import { NAVIGATION_EVENT, currentLocation, navigateTo, subscribeToLocation } from './router';

function fakeBrowser(initialPath = '/') {
  const listeners = new Map<string, Set<() => void>>();
  const location = {
    origin: 'http://localhost',
    pathname: initialPath,
    search: '',
    hash: '',
    assign: vi.fn(),
  };

  function applyUrl(url: string) {
    const next = new URL(url, location.origin);
    location.pathname = next.pathname;
    location.search = next.search;
    location.hash = next.hash;
  }

  const history = {
    pushState: vi.fn((_data: unknown, _unused: string, url: string) => applyUrl(url)),
    replaceState: vi.fn((_data: unknown, _unused: string, url: string) => applyUrl(url)),
  };

  const addEventListener = vi.fn((type: string, listener: () => void) => {
    const set = listeners.get(type) ?? new Set();
    set.add(listener);
    listeners.set(type, set);
  });

  const removeEventListener = vi.fn((type: string, listener: () => void) => {
    listeners.get(type)?.delete(listener);
  });

  const dispatchEvent = vi.fn((event: Event) => {
    for (const listener of listeners.get(event.type) ?? []) {
      listener();
    }
    return true;
  });

  const windowStub = {
    location,
    history,
    scrollTo: vi.fn(),
    addEventListener,
    removeEventListener,
    dispatchEvent,
  };

  vi.stubGlobal('window', windowStub);
  return { windowStub, location, history, listeners };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('navigateTo', () => {
  it('empilha rota interna, rola ao topo e avisa os assinantes', () => {
    const { windowStub, history, location } = fakeBrowser('/');

    navigateTo('/sobre');

    expect(history.pushState).toHaveBeenCalledWith(null, '', '/sobre');
    expect(location.pathname).toBe('/sobre');
    expect(windowStub.scrollTo).toHaveBeenCalledWith(0, 0);
    expect(windowStub.dispatchEvent).toHaveBeenCalledTimes(1);
    expect(windowStub.dispatchEvent.mock.calls[0]?.[0].type).toBe(NAVIGATION_EVENT);
  });

  it('substitui a entrada quando replace é pedido', () => {
    const { history } = fakeBrowser('/');

    navigateTo('/app?demo=1', { replace: true });

    expect(history.replaceState).toHaveBeenCalledWith(null, '', '/app?demo=1');
    expect(history.pushState).not.toHaveBeenCalled();
  });

  it('deixa destino externo para o navegador', () => {
    const { windowStub, history } = fakeBrowser('/');

    navigateTo('https://example.com/fora');

    expect(windowStub.location.assign).toHaveBeenCalledWith('https://example.com/fora');
    expect(history.pushState).not.toHaveBeenCalled();
    expect(windowStub.dispatchEvent).not.toHaveBeenCalled();
  });
});

describe('currentLocation e subscribeToLocation', () => {
  it('traduz o pathname na rota e limpa as duas assinaturas', () => {
    const { windowStub } = fakeBrowser('/sobre/');

    expect(currentLocation()).toMatchObject({ pathname: '/sobre/', route: 'about' });

    const listener = vi.fn();
    const unsubscribe = subscribeToLocation(listener);

    expect(windowStub.addEventListener).toHaveBeenCalledWith('popstate', listener);
    expect(windowStub.addEventListener).toHaveBeenCalledWith(NAVIGATION_EVENT, listener);

    unsubscribe();

    expect(windowStub.removeEventListener).toHaveBeenCalledWith('popstate', listener);
    expect(windowStub.removeEventListener).toHaveBeenCalledWith(NAVIGATION_EVENT, listener);
  });
});
