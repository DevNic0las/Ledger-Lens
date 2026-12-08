import { describe, expect, it } from 'vitest';
import {
  afterConflict,
  afterSuccess,
  newIdempotencyState,
  startAttempt,
  transactionFingerprint,
} from './idempotency';
import type { TransactionRequest } from '@/types';

const KEY_A = '11111111-1111-4111-8111-111111111111';
const KEY_B = '22222222-2222-4222-8222-222222222222';
const KEY_C = '33333333-3333-4333-8333-333333333333';

const ACCOUNT_1 = 'a5296991-c5f0-4f92-9b80-89949a038457';
const ACCOUNT_2 = 'd314211b-88af-4ffd-98d7-68349976cfc8';

function request(overrides: Partial<TransactionRequest> = {}): TransactionRequest {
  return {
    description: 'Pix para mercado',
    entries: [
      { accountId: ACCOUNT_1, direction: 'DEBIT', amountCents: 10000 },
      { accountId: ACCOUNT_2, direction: 'CREDIT', amountCents: 10000 },
    ],
    ...overrides,
  };
}

/** Fábrica determinística: devolve as chaves do roteiro, na ordem. */
function keySequence(...keys: string[]) {
  let index = 0;
  return () => {
    if (index >= keys.length) {
      throw new Error('fábrica de chaves esgotada');
    }
    return keys[index++];
  };
}

describe('newIdempotencyState', () => {
  it('nasce com uma chave e sem tentativa', () => {
    const state = newIdempotencyState(keySequence(KEY_A));
    expect(state).toEqual({ key: KEY_A, attemptedFingerprint: null });
  });
});

describe('startAttempt', () => {
  it('primeira tentativa mantém a chave do formulário', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const state = startAttempt(initial, transactionFingerprint(request()), keySequence());

    expect(state.key).toBe(KEY_A);
    expect(state.attemptedFingerprint).toBe(transactionFingerprint(request()));
  });

  it('retry com o mesmo conteúdo reutiliza a MESMA chave', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const fingerprint = transactionFingerprint(request());
    const first = startAttempt(initial, fingerprint, keySequence());
    const retry = startAttempt(first, fingerprint, keySequence());

    expect(retry.key).toBe(KEY_A);
  });

  it('mudar a descrição depois de uma tentativa gera chave nova', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const first = startAttempt(initial, transactionFingerprint(request()), keySequence());
    const changed = startAttempt(
      first,
      transactionFingerprint(request({ description: 'Pix para padaria' })),
      keySequence(KEY_B),
    );

    expect(changed.key).toBe(KEY_B);
    expect(changed.attemptedFingerprint).toBe(
      transactionFingerprint(request({ description: 'Pix para padaria' })),
    );
  });

  it('mudar valor, conta ou direção de uma linha gera chave nova', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const first = startAttempt(initial, transactionFingerprint(request()), keySequence());

    const newAmount = startAttempt(
      first,
      transactionFingerprint(
        request({
          entries: [
            { accountId: ACCOUNT_1, direction: 'DEBIT', amountCents: 9999 },
            { accountId: ACCOUNT_2, direction: 'CREDIT', amountCents: 9999 },
          ],
        }),
      ),
      keySequence(KEY_B),
    );
    expect(newAmount.key).toBe(KEY_B);

    const newAccount = startAttempt(
      first,
      transactionFingerprint(
        request({
          entries: [
            { accountId: ACCOUNT_2, direction: 'DEBIT', amountCents: 10000 },
            { accountId: ACCOUNT_1, direction: 'CREDIT', amountCents: 10000 },
          ],
        }),
      ),
      keySequence(KEY_C),
    );
    expect(newAccount.key).toBe(KEY_C);
  });

  it('reordenar as linhas NÃO muda a identidade (é multiconjunto)', () => {
    const forward = request();
    const reversed = request({ entries: [...forward.entries].reverse() });

    expect(transactionFingerprint(forward)).toBe(transactionFingerprint(reversed));
  });

  it('linha duplicada conta: adicionar uma linha igual muda a identidade', () => {
    const base = request();
    const withDuplicate = request({
      entries: [...base.entries, base.entries[0]],
    });

    expect(transactionFingerprint(withDuplicate)).not.toBe(transactionFingerprint(base));
  });

  it('descrição compara byte a byte: espaço no fim muda a identidade', () => {
    expect(transactionFingerprint(request({ description: 'Pix' }))).not.toBe(
      transactionFingerprint(request({ description: 'Pix ' })),
    );
  });
});

describe('afterSuccess', () => {
  it('gera chave nova e esquece a tentativa', () => {
    const state = afterSuccess(keySequence(KEY_B));

    expect(state).toEqual({ key: KEY_B, attemptedFingerprint: null });
  });

  it('o formulário seguinte usa a chave nova na primeira tentativa', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const first = startAttempt(initial, transactionFingerprint(request()), keySequence());
    const cleared = afterSuccess(keySequence(KEY_B));
    const next = startAttempt(cleared, transactionFingerprint(request()), keySequence());

    expect(first.key).toBe(KEY_A);
    expect(next.key).toBe(KEY_B);
  });
});

describe('afterConflict', () => {
  it('gera chave nova para permitir reenviar o mesmo conteúdo', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const conflict = startAttempt(initial, transactionFingerprint(request()), keySequence());
    const recovered = afterConflict(keySequence(KEY_B));
    const resend = startAttempt(recovered, transactionFingerprint(request()), keySequence());

    expect(conflict.key).toBe(KEY_A);
    expect(resend.key).toBe(KEY_B);
    expect(resend.attemptedFingerprint).toBe(transactionFingerprint(request()));
  });
});
