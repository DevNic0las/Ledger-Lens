import { describe, expect, it } from 'vitest';
import { decideScreenState } from './screenState';

describe('decideScreenState', () => {
  it('vira estado de sugestão quando a resposta traz accountId e confiança', () => {
    const state = decideScreenState({
      kind: 'ok',
      body: { accountId: '7d1e6a1e-1f2b-4c3d-9e8f-0a1b2c3d4e5f', confidence: 0.95 },
    });

    expect(state).toEqual({
      kind: 'suggestion',
      accountId: '7d1e6a1e-1f2b-4c3d-9e8f-0a1b2c3d4e5f',
      confidence: 0.95,
    });
  });

  it('vira estado sem sugestão quando a resposta não traz accountId', () => {
    const state = decideScreenState({ kind: 'ok', body: { confidence: 0.35 } });

    expect(state).toEqual({ kind: 'noSuggestion', confidence: 0.35 });
  });

  it('vira estado de erro quando a chamada falha em nível de rede', () => {
    const state = decideScreenState({ kind: 'network' });

    expect(state).toEqual(expect.objectContaining({ kind: 'error' }));
  });

  it('vira estado de erro quando o servidor responde 4xx ou 5xx', () => {
    for (const status of [400, 401, 500, 502]) {
      const state = decideScreenState({ kind: 'http', status });

      expect(state).toEqual(expect.objectContaining({ kind: 'error' }));
    }
  });

  it('vira estado de erro quando o corpo 200 não tem o formato contratado', () => {
    expect(decideScreenState({ kind: 'ok', body: {} }).kind).toBe('error');
    expect(decideScreenState({ kind: 'ok', body: null }).kind).toBe('error');
    expect(
      decideScreenState({ kind: 'ok', body: { accountId: 42, confidence: 'alta' } }).kind,
    ).toBe('error');
  });
});
