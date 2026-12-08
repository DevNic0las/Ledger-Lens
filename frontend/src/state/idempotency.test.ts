import { describe, expect, it } from 'vitest';
import {
  PENDING_ATTEMPT_STORAGE_KEY,
  createSessionPendingAttemptStore,
  newIdempotencyState,
  restoreIdempotencyState,
  settleAttempt,
  startAttempt,
  transactionContentHash,
  type IdempotencyState,
  type PendingAttempt,
  type PendingAttemptStore,
} from './idempotency';
import type { TransactionRequest } from '@/types';

const KEY_A = '11111111-1111-4111-8111-111111111111';
const KEY_B = '22222222-2222-4222-8222-222222222222';
const KEY_C = '33333333-3333-4333-8333-333333333333';

const ACCOUNT_1 = 'a5296991-c5f0-4f92-9b80-89949a038457';
const ACCOUNT_2 = 'd314211b-88af-4ffd-98d7-68349976cfc8';

const PENDING: PendingAttempt = { key: KEY_A, contentHash: 'hash-da-tentativa' };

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

/** `sessionStorage` de mentira: só o mínimo que a fábrica usa. */
class FakeStorage {
  private readonly items = new Map<string, string>();

  getItem(key: string): string | null {
    return this.items.get(key) ?? null;
  }

  setItem(key: string, value: string): void {
    this.items.set(key, value);
  }

  removeItem(key: string): void {
    this.items.delete(key);
  }

  has(key: string): boolean {
    return this.items.has(key);
  }
}

function storeOn(storage: FakeStorage): PendingAttemptStore {
  return createSessionPendingAttemptStore(() => storage);
}

function pendingStore(): { storage: FakeStorage; store: PendingAttemptStore } {
  const storage = new FakeStorage();
  const store = storeOn(storage);
  store.write(PENDING);
  return { storage, store };
}

describe('transactionContentHash', () => {
  it('é estável para o mesmo conteúdo e não expõe a descrição', () => {
    const first = transactionContentHash(request());
    const second = transactionContentHash(request());

    expect(first).toBe(second);
    expect(first).not.toContain('mercado');
    expect(first.length).toBeGreaterThan(0);
  });

  it('reordenar as linhas NÃO muda a identidade (é multiconjunto)', () => {
    const forward = request();
    const reversed = request({ entries: [...forward.entries].reverse() });

    expect(transactionContentHash(forward)).toBe(transactionContentHash(reversed));
  });

  it('mudar a descrição muda o hash, inclusive espaço no fim (byte a byte)', () => {
    expect(transactionContentHash(request({ description: 'Pix' }))).not.toBe(
      transactionContentHash(request({ description: 'Pix ' })),
    );
    expect(transactionContentHash(request({ description: 'Pix' }))).not.toBe(
      transactionContentHash(request({ description: 'Pix para padaria' })),
    );
  });

  it('mudar valor, conta ou direção de uma linha muda o hash', () => {
    const base = transactionContentHash(request());

    const newAmount = transactionContentHash(
      request({
        entries: [
          { accountId: ACCOUNT_1, direction: 'DEBIT', amountCents: 9999 },
          { accountId: ACCOUNT_2, direction: 'CREDIT', amountCents: 9999 },
        ],
      }),
    );
    const newAccount = transactionContentHash(
      request({
        entries: [
          { accountId: ACCOUNT_2, direction: 'DEBIT', amountCents: 10000 },
          { accountId: ACCOUNT_1, direction: 'CREDIT', amountCents: 10000 },
        ],
      }),
    );
    const newDirection = transactionContentHash(
      request({
        entries: [
          { accountId: ACCOUNT_1, direction: 'CREDIT', amountCents: 10000 },
          { accountId: ACCOUNT_2, direction: 'CREDIT', amountCents: 10000 },
        ],
      }),
    );

    expect(newAmount).not.toBe(base);
    expect(newAccount).not.toBe(base);
    expect(newDirection).not.toBe(base);
  });

  it('linha duplicada conta: adicionar uma linha igual muda o hash', () => {
    const base = request();

    expect(
      transactionContentHash(
        request({ entries: [...base.entries, base.entries[0]] }),
      ),
    ).not.toBe(transactionContentHash(base));
  });
});

describe('newIdempotencyState', () => {
  it('nasce com uma chave e sem tentativa', () => {
    const state = newIdempotencyState(keySequence(KEY_A));

    expect(state).toEqual({ key: KEY_A, attemptedHash: null });
  });
});

describe('startAttempt', () => {
  it('primeira tentativa mantém a chave do formulário e grava o hash', () => {
    const hash = transactionContentHash(request());
    const initial = newIdempotencyState(keySequence(KEY_A));
    const state = startAttempt(initial, hash, keySequence());

    expect(state).toEqual({ key: KEY_A, attemptedHash: hash });
  });

  it('retry com o mesmo conteúdo reutiliza a MESMA chave', () => {
    const hash = transactionContentHash(request());
    const initial = newIdempotencyState(keySequence(KEY_A));
    const first = startAttempt(initial, hash, keySequence());
    const retry = startAttempt(first, hash, keySequence());

    expect(retry.key).toBe(KEY_A);
    expect(retry.attemptedHash).toBe(hash);
  });

  it('mudar o conteúdo depois de uma tentativa gera chave nova', () => {
    const initial = newIdempotencyState(keySequence(KEY_A));
    const first = startAttempt(initial, transactionContentHash(request()), keySequence());
    const changed = startAttempt(
      first,
      transactionContentHash(request({ description: 'Pix para padaria' })),
      keySequence(KEY_B),
    );

    expect(changed.key).toBe(KEY_B);
    expect(changed.attemptedHash).toBe(
      transactionContentHash(request({ description: 'Pix para padaria' })),
    );
  });
});

describe('restoreIdempotencyState', () => {
  it('sem tentativa pendente, gera chave nova', () => {
    const store = storeOn(new FakeStorage());

    expect(restoreIdempotencyState(store, keySequence(KEY_C))).toEqual({
      key: KEY_C,
      attemptedHash: null,
    });
  });

  it('com tentativa pendente, adota a chave e o hash salvos sem gerar outra chave', () => {
    const { store } = pendingStore();

    expect(restoreIdempotencyState(store, keySequence())).toEqual({
      key: KEY_A,
      attemptedHash: PENDING.contentHash,
    });
  });

  it('registro corrompido é ignorado e gera chave nova', () => {
    const storage = new FakeStorage();
    storage.setItem(PENDING_ATTEMPT_STORAGE_KEY, '{"key": "", "contentHash": "x"}');
    const store = storeOn(storage);

    expect(restoreIdempotencyState(store, keySequence(KEY_C))).toEqual({
      key: KEY_C,
      attemptedHash: null,
    });
  });
});

describe('createSessionPendingAttemptStore', () => {
  it('grava, lê e apaga a tentativa pendente', () => {
    const storage = new FakeStorage();
    const store = storeOn(storage);

    expect(store.read()).toBeNull();

    store.write(PENDING);
    expect(store.read()).toEqual(PENDING);
    expect(storage.has(PENDING_ATTEMPT_STORAGE_KEY)).toBe(true);

    store.clear();
    expect(store.read()).toBeNull();
    expect(storage.has(PENDING_ATTEMPT_STORAGE_KEY)).toBe(false);
  });

  it('funciona sem sessionStorage (null): não lança e não guarda nada', () => {
    const store = createSessionPendingAttemptStore(() => null);

    expect(store.read()).toBeNull();
    expect(() => store.write(PENDING)).not.toThrow();
    expect(() => store.clear()).not.toThrow();
    expect(store.read()).toBeNull();
  });

  it('sem o global sessionStorage (Node/SSR), o store real degrada para "sem persistência"', () => {
    // Este teste roda com `environment: 'node'`: o global não existe. É o caminho padrão
    // do store em produção quando o navegador bloqueia o storage.
    expect(typeof sessionStorage).toBe('undefined');
    const store = createSessionPendingAttemptStore();

    expect(store.read()).toBeNull();
    expect(() => store.write(PENDING)).not.toThrow();
    expect(() => store.clear()).not.toThrow();
  });

  it('não propaga erro quando o acesso ao storage lança (modo privado)', () => {
    const store = createSessionPendingAttemptStore(() => {
      throw new Error('SecurityError');
    });

    expect(store.read()).toBeNull();
    expect(() => store.write(PENDING)).not.toThrow();
    expect(() => store.clear()).not.toThrow();
  });

  it('não propaga erro quando o storage está cheio ou bloqueado', () => {
    const blocked = {
      getItem: () => null,
      setItem: () => {
        throw new Error('QuotaExceededError');
      },
      removeItem: () => {
        throw new Error('SecurityError');
      },
    };
    const store = createSessionPendingAttemptStore(() => blocked);

    expect(() => store.write(PENDING)).not.toThrow();
    expect(() => store.clear()).not.toThrow();
    expect(store.read()).toBeNull();
  });

  it('ignora registro que não é JSON ou não tem chave/hash válidos', () => {
    const invalid = [
      'não é json',
      'null',
      '[]',
      '{"contentHash":"x"}',
      '{"key":"x"}',
      '{"key":"","contentHash":"x"}',
      '{"key":"x","contentHash":1}',
    ];

    for (const raw of invalid) {
      const storage = new FakeStorage();
      storage.setItem(PENDING_ATTEMPT_STORAGE_KEY, raw);
      expect(storeOn(storage).read()).toBeNull();
    }
  });
});

describe('settleAttempt', () => {
  const attempt: IdempotencyState = { key: KEY_A, attemptedHash: PENDING.contentHash };

  it.each([201, 200, 409])('apaga a chave pendente e gera chave nova em %i', (status) => {
    const { storage, store } = pendingStore();
    const next = settleAttempt(attempt, status, store, keySequence(KEY_B));

    expect(next).toEqual({ key: KEY_B, attemptedHash: null });
    expect(store.read()).toBeNull();
    expect(storage.has(PENDING_ATTEMPT_STORAGE_KEY)).toBe(false);
  });

  it.each([null, 500, 502, 422, 429, 400, 401])('mantém a chave pendente em %s', (status) => {
    const { store } = pendingStore();
    const next = settleAttempt(attempt, status, store, keySequence());

    expect(next).toBe(attempt);
    expect(store.read()).toEqual(PENDING);
  });
});

describe('retry depois de reabrir a aba', () => {
  it('mesmo conteúdo reutiliza a chave pendente (erro de rede mantém)', () => {
    const storage = new FakeStorage();
    const store = storeOn(storage);
    const hash = transactionContentHash(request());

    const attempt = startAttempt(newIdempotencyState(keySequence(KEY_A)), hash, keySequence());
    store.write({ key: attempt.key, contentHash: hash });

    // Erro de rede: sem status, a tentativa fica pendente.
    const kept = settleAttempt(attempt, null, store, keySequence());
    expect(kept.key).toBe(KEY_A);
    expect(store.read()).toEqual({ key: KEY_A, contentHash: hash });

    // A aba recarrega: a chave vem do storage e o mesmo conteúdo a reutiliza.
    const restored = restoreIdempotencyState(store, keySequence());
    const retry = startAttempt(restored, transactionContentHash(request()), keySequence());

    expect(restored).toEqual({ key: KEY_A, attemptedHash: hash });
    expect(retry.key).toBe(KEY_A);
  });

  it('conteúdo diferente renova a chave e regrava o hash persistido', () => {
    const storage = new FakeStorage();
    const store = storeOn(storage);
    const firstHash = transactionContentHash(request());
    const first = startAttempt(newIdempotencyState(keySequence(KEY_A)), firstHash, keySequence());
    store.write({ key: first.key, contentHash: firstHash });

    const restored = restoreIdempotencyState(store, keySequence());
    const changedHash = transactionContentHash(request({ description: 'Pix para padaria' }));
    const changed = startAttempt(restored, changedHash, keySequence(KEY_B));
    store.write({ key: changed.key, contentHash: changedHash });

    expect(changed.key).toBe(KEY_B);

    const reloaded = restoreIdempotencyState(store, keySequence());
    expect(reloaded).toEqual({ key: KEY_B, attemptedHash: changedHash });
    expect(startAttempt(reloaded, changedHash, keySequence()).key).toBe(KEY_B);
    expect(
      startAttempt(reloaded, transactionContentHash(request()), keySequence(KEY_C)).key,
    ).toBe(KEY_C);
  });

  it('201/200/409 encerram a tentativa: reabrir depois gera chave nova', () => {
    const { store } = pendingStore();
    const attempt: IdempotencyState = { key: KEY_A, attemptedHash: PENDING.contentHash };

    settleAttempt(attempt, 201, store, keySequence(KEY_B));

    expect(restoreIdempotencyState(store, keySequence(KEY_C))).toEqual({
      key: KEY_C,
      attemptedHash: null,
    });
  });
});
