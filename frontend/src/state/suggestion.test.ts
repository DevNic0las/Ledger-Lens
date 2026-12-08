import { describe, expect, it } from 'vitest';
import {
  canApplySuggestion,
  decideSuggestion,
  shouldSuggest,
  suggestionHeadline,
} from './suggestion';

describe('shouldSuggest', () => {
  it('não chama a API para descrição vazia ou só espaços', () => {
    expect(shouldSuggest('')).toBe(false);
    expect(shouldSuggest('   ')).toBe(false);
    expect(shouldSuggest('\n\t')).toBe(false);
  });

  it('chama a API a partir de um caractere útil', () => {
    expect(shouldSuggest('p')).toBe(true);
    expect(shouldSuggest('  padaria  ')).toBe(true);
  });

  it('não chama a API acima do limite de 200 do backend', () => {
    expect(shouldSuggest('a'.repeat(200))).toBe(true);
    expect(shouldSuggest('a'.repeat(201))).toBe(false);
  });
});

describe('decideSuggestion', () => {
  it('200 com accountId vira sugestão aplicável com confiança', () => {
    const view = decideSuggestion({
      kind: 'ok',
      body: { accountId: '6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c', confidence: 0.97 },
    });

    expect(view).toEqual({
      kind: 'suggested',
      accountId: '6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c',
      confidence: 0.97,
    });
    expect(canApplySuggestion(view)).toBe(true);
    expect(suggestionHeadline(view)).toBe('Sugestão de conta (97%)');
  });

  it('200 sem accountId (abaixo do limiar) vira "sem sugestão"', () => {
    const view = decideSuggestion({ kind: 'ok', body: { confidence: 0.0 } });

    expect(view).toEqual({ kind: 'none', confidence: 0 });
    expect(canApplySuggestion(view)).toBe(false);
    expect(suggestionHeadline(view)).toBe('Sem sugestão acima do limiar');
  });

  it('200 com confiança parcial mas sem conta não aplica nada', () => {
    const view = decideSuggestion({ kind: 'ok', body: { confidence: 0.4 } });

    expect(view.kind).toBe('none');
    expect(canApplySuggestion(view)).toBe(false);
  });

  it('502 vira "sugestão indisponível" pelo provedor, sem bloquear o form', () => {
    const view = decideSuggestion({ kind: 'http', status: 502 });

    expect(view).toEqual({ kind: 'unavailable', reason: 'provider', status: 502 });
    expect(canApplySuggestion(view)).toBe(false);
    expect(suggestionHeadline(view)).toBe('Sugestão indisponível');
  });

  it('429 vira indisponível com motivo de rate limit', () => {
    const view = decideSuggestion({ kind: 'http', status: 429 });

    expect(view).toEqual({ kind: 'unavailable', reason: 'rateLimited', status: 429 });
    expect(suggestionHeadline(view)).toBe('Sugestão indisponível (rate limit)');
  });

  it('falha de rede vira indisponível', () => {
    expect(decideSuggestion({ kind: 'network' })).toEqual({
      kind: 'unavailable',
      reason: 'network',
      status: null,
    });
  });

  it('400 e demais status viram indisponível com o status preservado', () => {
    expect(decideSuggestion({ kind: 'http', status: 400 })).toEqual({
      kind: 'unavailable',
      reason: 'http',
      status: 400,
    });
    expect(decideSuggestion({ kind: 'http', status: 500 }).kind).toBe('unavailable');
  });

  it('corpo 200 fora do contrato vira indisponível, não sugestão', () => {
    expect(decideSuggestion({ kind: 'ok', body: null }).kind).toBe('unavailable');
    expect(decideSuggestion({ kind: 'ok', body: {} }).kind).toBe('unavailable');
    expect(decideSuggestion({ kind: 'ok', body: { confidence: 'alta' } }).kind).toBe('unavailable');
  });

  it('accountId que não é UUID não é usado como sugestão', () => {
    const view = decideSuggestion({ kind: 'ok', body: { accountId: 42, confidence: 0.97 } });

    expect(view.kind).toBe('none');
  });
});
