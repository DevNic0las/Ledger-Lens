import { describe, expect, it } from 'vitest';
import { importErrorFeedback } from './importFeedback';

describe('importErrorFeedback — decisão por code', () => {
  it('413 ARQUIVO_MUITO_GRANDE avisa sobre o tamanho', () => {
    const result = importErrorFeedback(413, {
      code: 'ARQUIVO_MUITO_GRANDE',
      message: 'The uploaded file exceeds the maximum allowed size',
    });

    expect(result.kind).toBe('tooLarge');
    expect(result.httpStatus).toBe(413);
    expect(result.code).toBe('ARQUIVO_MUITO_GRANDE');
    expect(result.message).toContain('5 MB');
  });

  it('415 FORMATO_NAO_SUPORTADO avisa sobre o formato', () => {
    const result = importErrorFeedback(415, { code: 'FORMATO_NAO_SUPORTADO' });

    expect(result.kind).toBe('unsupportedType');
    expect(result.message).toContain('PNG');
  });

  it('422 EXTRACAO_INVALIDA pede um print mais nítido', () => {
    const result = importErrorFeedback(422, {
      code: 'EXTRACAO_INVALIDA',
      message: 'Line 1: invalid amount',
    });

    expect(result.kind).toBe('invalidExtraction');
    expect(result.message).toContain('nítido');
    // A mensagem crua do backend não é a orientação principal: o guia é fixo.
    expect(result.message).not.toContain('invalid amount');
  });

  it('429 LIMITE_DE_USO usa o Retry-After do corpo', () => {
    const result = importErrorFeedback(429, {
      code: 'LIMITE_DE_USO',
      message: 'Usage limit reached. Retry after 30 seconds.',
      retryAfterSeconds: 30,
    });

    expect(result.kind).toBe('usageLimit');
    expect(result.retryAfterSeconds).toBe(30);
    expect(result.message).toContain('30s');
  });

  it('502 PROVEDOR_INDISPONIVEL e 504 TEMPO_LIMITE_EXCEDIDO apontam para o serviço de leitura', () => {
    const unavailable = importErrorFeedback(502, { code: 'PROVEDOR_INDISPONIVEL' });
    expect(unavailable.kind).toBe('providerUnavailable');

    const timeout = importErrorFeedback(504, { code: 'TEMPO_LIMITE_EXCEDIDO' });
    expect(timeout.kind).toBe('providerTimeout');
  });

  it('400 ARQUIVO_VAZIO explica o arquivo vazio', () => {
    const result = importErrorFeedback(400, { code: 'ARQUIVO_VAZIO' });

    expect(result.kind).toBe('emptyFile');
    expect(result.message).toContain('vazio');
  });
});

describe('importErrorFeedback — sem code, decide pelo status', () => {
  it('401 vira sessão expirada (modo demo desligado exige login)', () => {
    const result = importErrorFeedback(401, null);

    expect(result.kind).toBe('unauthorized');
    expect(result.message).toContain('Entre de novo');
  });

  it('429 sem code mantém o Retry-After vindo do header', () => {
    const result = importErrorFeedback(429, { retryAfterSeconds: 12 });

    expect(result.kind).toBe('usageLimit');
    expect(result.retryAfterSeconds).toBe(12);
  });

  it('504 sem code vira timeout do serviço de leitura', () => {
    const result = importErrorFeedback(504, null);

    expect(result.kind).toBe('providerTimeout');
  });

  it('502 sem code vira serviço indisponível', () => {
    const result = importErrorFeedback(502, null);

    expect(result.kind).toBe('providerUnavailable');
  });
});

describe('importErrorFeedback — rede', () => {
  it('sem resposta vira falha de rede', () => {
    const result = importErrorFeedback(null, null);

    expect(result.kind).toBe('network');
    expect(result.httpStatus).toBeNull();
  });

  it('status inesperado cai em inesperado com a mensagem do backend', () => {
    const result = importErrorFeedback(418, { code: undefined, message: 'teapot' });

    expect(result.kind).toBe('unexpected');
    expect(result.message).toContain('teapot');
  });
});
