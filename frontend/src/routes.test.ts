import { describe, expect, it } from 'vitest';
import {
  DEMO_ENTRY_PATH,
  descriptionForRoute,
  isDemoEntry,
  routeFromPathname,
  titleForRoute,
} from './routes';

describe('routeFromPathname', () => {
  it('reconhece a home em / e em /index.html', () => {
    expect(routeFromPathname('/')).toBe('home');
    expect(routeFromPathname('/index.html')).toBe('home');
  });

  it('reconhece /sobre com e sem barra final', () => {
    expect(routeFromPathname('/sobre')).toBe('about');
    expect(routeFromPathname('/sobre/')).toBe('about');
  });

  it('reconhece /app com e sem barra final', () => {
    expect(routeFromPathname('/app')).toBe('app');
    expect(routeFromPathname('/app/')).toBe('app');
  });

  it('não confunde prefixos parecidos com rotas conhecidas', () => {
    expect(routeFromPathname('/sobremesa')).toBe('not-found');
    expect(routeFromPathname('/app/demo')).toBe('not-found');
    expect(routeFromPathname('/qualquer')).toBe('not-found');
  });
});

describe('entrada direta da demo', () => {
  it('reconhece o parâmetro demo=1', () => {
    expect(isDemoEntry('?demo=1')).toBe(true);
    expect(isDemoEntry('demo=1')).toBe(true);
    expect(isDemoEntry('?outro=1&demo=1')).toBe(true);
  });

  it('ignora outros valores e a ausência do parâmetro', () => {
    expect(isDemoEntry('')).toBe(false);
    expect(isDemoEntry('?demo=0')).toBe(false);
    expect(isDemoEntry('?demo=true')).toBe(false);
    expect(isDemoEntry('?outro=1')).toBe(false);
  });

  it('aponta para /app com o parâmetro', () => {
    expect(DEMO_ENTRY_PATH).toBe('/app?demo=1');
    expect(routeFromPathname('/app')).toBe('app');
  });
});

describe('metadados de rota', () => {
  it('tem título não vazio e distinto para cada rota', () => {
    const titles = (['home', 'about', 'app', 'not-found'] as const).map(titleForRoute);
    expect(titles.every((title) => title.trim().length > 0)).toBe(true);
    expect(new Set(titles).size).toBe(titles.length);
  });

  it('tem descrição não vazia para cada rota', () => {
    for (const route of ['home', 'about', 'app', 'not-found'] as const) {
      expect(descriptionForRoute(route).trim().length).toBeGreaterThan(20);
    }
  });

  it('não usa travessão em títulos nem descrições', () => {
    for (const route of ['home', 'about', 'app', 'not-found'] as const) {
      expect(titleForRoute(route)).not.toContain('—');
      expect(descriptionForRoute(route)).not.toContain('—');
    }
  });
});
