import { describe, expect, it } from 'vitest';
import {
  errorFeedback,
  httpBadgeLabel,
  isSuccessFeedback,
  requiresFreshKey,
  successFeedback,
} from './postFeedback';
import type { Transaction } from '@/types';

const TRANSACTION: Transaction = {
  id: '559bf060-7417-4248-9efb-f453b55b5979',
  occurredAt: '2026-12-07T23:53:37.792401Z',
  description: 'Pix para mercado',
  entries: [
    {
      id: 'aed10bb2-930b-4d01-99df-fecb79d04397',
      accountId: 'a5296991-c5f0-4f92-9b80-89949a038457',
      direction: 'DEBIT',
      amountCents: 10000,
    },
    {
      id: 'fb608751-57a4-4f00-9f9f-42799a4cc5ef',
      accountId: 'd314211b-88af-4ffd-98d7-68349976cfc8',
      direction: 'CREDIT',
      amountCents: 10000,
    },
  ],
};

describe('successFeedback', () => {
  it('201 é "lançamento registrado" com a transação gravada', () => {
    const result = successFeedback(201, TRANSACTION, false);

    expect(result.kind).toBe('created');
    expect(result.httpStatus).toBe(201);
    expect(result.transaction).toBe(TRANSACTION);
    expect(result.title).toBe('Lançamento registrado');
    expect(isSuccessFeedback(result)).toBe(true);
  });

  it('200 é repetição idempotente e mostra a transação ORIGINAL devolvida', () => {
    const original = { ...TRANSACTION, id: '00000000-0000-4000-8000-000000000000' };
    const result = successFeedback(200, original, true);

    expect(result.kind).toBe('replayed');
    expect(result.httpStatus).toBe(200);
    expect(result.transaction?.id).toBe(original.id);
    expect(result.title).toBe('Esta transação já havia sido registrada');
    expect(isSuccessFeedback(result)).toBe(true);
  });

  it('não exige chave nova depois de sucesso', () => {
    expect(requiresFreshKey(successFeedback(201, TRANSACTION, false))).toBe(false);
  });
});

describe('errorFeedback — decisão por code', () => {
  it('409 IDEMPOTENCY_KEY_CONFLICT pede chave nova', () => {
    const result = errorFeedback(409, { code: 'IDEMPOTENCY_KEY_CONFLICT', message: 'reused' });

    expect(result.kind).toBe('keyConflict');
    expect(result.httpStatus).toBe(409);
    expect(result.code).toBe('IDEMPOTENCY_KEY_CONFLICT');
    expect(requiresFreshKey(result)).toBe(true);
    expect(isSuccessFeedback(result)).toBe(false);
  });

  it('422 TRANSACTION_UNBALANCED explica débitos ≠ créditos', () => {
    const result = errorFeedback(422, {
      code: 'TRANSACTION_UNBALANCED',
      message: 'Transaction is unbalanced',
    });

    expect(result.kind).toBe('unbalanced');
    expect(result.httpStatus).toBe(422);
    expect(result.message).toContain('débitos');
    expect(result.message).toContain('créditos');
  });

  it('422 TRANSACTION_ACCOUNT_NOT_FOUND carrega os ids faltantes', () => {
    const result = errorFeedback(422, {
      code: 'TRANSACTION_ACCOUNT_NOT_FOUND',
      message: 'Some accounts referenced by the transaction do not exist',
      missingAccountIds: ['99999999-9999-9999-9999-999999999999'],
    });

    expect(result.kind).toBe('accountNotFound');
    expect(result.missingAccountIds).toEqual(['99999999-9999-9999-9999-999999999999']);
    expect(result.message).toContain('99999999-9999-9999-9999-999999999999');
  });

  it('422 TRANSACTION_ACCOUNT_NOT_FOUND sem ids não inventa lista', () => {
    const result = errorFeedback(422, { code: 'TRANSACTION_ACCOUNT_NOT_FOUND' });

    expect(result.missingAccountIds).toEqual([]);
    expect(result.message).toBe('Sem os ids das contas na resposta.');
  });

  it('422 TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE fala de valor positivo', () => {
    const result = errorFeedback(422, { code: 'TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE' });

    expect(result.kind).toBe('amountNotPositive');
    expect(result.message).toContain('maior que zero');
  });

  it('422 TRANSACTION_TOO_FEW_ENTRIES fala de dois lançamentos', () => {
    const result = errorFeedback(422, { code: 'TRANSACTION_TOO_FEW_ENTRIES' });

    expect(result.kind).toBe('tooFewEntries');
    expect(result.message).toContain('dois lançamentos');
  });

  it('429 RATE_LIMITED traz os segundos de espera e não vira laço', () => {
    const result = errorFeedback(429, { code: 'RATE_LIMITED', retryAfterSeconds: 12 });

    expect(result.kind).toBe('rateLimited');
    expect(result.retryAfterSeconds).toBe(12);
    expect(result.message).toContain('não repete');
  });

  it('401 desloga e é reconhecido pelo code', () => {
    const result = errorFeedback(401, { code: 'UNAUTHORIZED' });

    expect(result.kind).toBe('unauthorized');
  });

  it('400 INVALID_REQUEST_BODY mostra a mensagem do backend', () => {
    const result = errorFeedback(400, {
      code: 'INVALID_REQUEST_BODY',
      message: 'description must not be blank',
    });

    expect(result.kind).toBe('invalidRequest');
    expect(result.message).toBe('description must not be blank');
  });

  it('400 MISSING_HEADER nomeia o header ausente', () => {
    const result = errorFeedback(400, {
      code: 'MISSING_HEADER',
      message: 'Required header is missing: Idempotency-Key',
    });

    expect(result.kind).toBe('missingHeader');
    expect(result.message).toContain('Idempotency-Key');
  });
});

describe('errorFeedback — fallback por status quando não há code', () => {
  it('trata 400 sem code como requisição inválida', () => {
    const result = errorFeedback(400, { detail: 'No static resource' });

    expect(result.kind).toBe('badRequest');
    expect(result.code).toBeNull();
    expect(result.message).toBe('No static resource');
  });

  it('trata 429 sem code como rate limit', () => {
    expect(errorFeedback(429, null).kind).toBe('rateLimited');
  });

  it('trata 500 sem code como erro do backend', () => {
    const result = errorFeedback(500, null);

    expect(result.kind).toBe('serverError');
    expect(result.message).toContain('500');
  });

  it('trata 502 sem code como serviço indisponível', () => {
    expect(errorFeedback(502, null).kind).toBe('providerProblem');
  });

  it('trata falha de rede (sem status) sem perder a mensagem de retry seguro', () => {
    const result = errorFeedback(null, null);

    expect(result.kind).toBe('network');
    expect(result.httpStatus).toBeNull();
    expect(result.message).toContain('mesmo conteúdo');
  });
});

describe('httpBadgeLabel', () => {
  it('mostra status e code quando ambos existem', () => {
    expect(httpBadgeLabel(errorFeedback(422, { code: 'TRANSACTION_UNBALANCED' }))).toBe(
      'HTTP 422 · TRANSACTION_UNBALANCED',
    );
  });

  it('mostra só o status quando não há code', () => {
    expect(httpBadgeLabel(errorFeedback(500, null))).toBe('HTTP 500');
  });

  it('mostra "sem resposta HTTP" em falha de rede', () => {
    expect(httpBadgeLabel(errorFeedback(null, null))).toBe('sem resposta HTTP');
  });
});
