import type { TransactionRequest } from '@/types';

/**
 * Decisão da chave de idempotência (contrato §6.5 e §6.5.1).
 *
 * Regras decididas com o usuário para a demo:
 * 1. a chave nasce com o formulário (ou quando ele é limpo);
 * 2. retry com o MESMO conteúdo reutiliza a mesma chave — é isso que faz o backend
 *    responder 200 com a transação original em vez de gravar duas vezes;
 * 3. se o usuário alterar QUALQUER campo depois de uma tentativa, a próxima tentativa
 *    usa chave nova (a chave antiga já está associada ao conteúdo antigo);
 * 4. depois de 201/200 (sucesso) e depois de 409 (conflito), a chave é nova;
 * 5. a tentativa pendente é persistida em `sessionStorage` (chave + hash do conteúdo),
 *    para que recarregar a aba depois de uma resposta perdida ainda permita o retry
 *    seguro. A persistência é best-effort: sem storage (modo privado, cota cheia,
 *    acesso bloqueado) o app continua funcionando, só perde a proteção da recarga.
 *
 * "Conteúdo" é exatamente a identidade do backend: `description` byte a byte (sem trim)
 * e o MULTICONJUNTO de `(accountId, direction, amountCents)` — ordem das linhas não conta,
 * quantidade repetida conta.
 */

export type IdempotencyState = {
  /** Chave que a próxima tentativa envia no header `Idempotency-Key`. */
  key: string;
  /** Hash do conteúdo da última tentativa; `null` = o formulário nunca tentou. */
  attemptedHash: string | null;
};

/** Registro persistido: a chave só vale para o conteúdo cujo hash foi salvo junto. */
export type PendingAttempt = {
  key: string;
  contentHash: string;
};

/**
 * Armazenamento da tentativa pendente. Interface pequena e injetável: o teste usa um
 * dublê e a tela usa `sessionStorage` (quando existe).
 */
export type PendingAttemptStore = {
  read: () => PendingAttempt | null;
  write: (pending: PendingAttempt) => void;
  clear: () => void;
};

export type KeyFactory = () => string;

/** Fonte real da chave: `crypto.randomUUID()` do navegador. */
export const createUuid: KeyFactory = () => crypto.randomUUID();

/** Chave do registro no `sessionStorage`. */
export const PENDING_ATTEMPT_STORAGE_KEY = 'ledgerlens.pending-idempotency-attempt';

export function newIdempotencyState(createKey: KeyFactory = createUuid): IdempotencyState {
  return { key: createKey(), attemptedHash: null };
}

/**
 * Estado a usar numa tentativa com este conteúdo.
 *
 * - nunca tentou, ou o conteúdo é o mesmo da última tentativa ⇒ reusa a chave;
 * - conteúdo diferente do que já foi tentado ⇒ chave nova.
 */
export function startAttempt(
  state: IdempotencyState,
  contentHash: string,
  createKey: KeyFactory = createUuid,
): IdempotencyState {
  if (state.attemptedHash === null || state.attemptedHash === contentHash) {
    return { key: state.key, attemptedHash: contentHash };
  }
  return { key: createKey(), attemptedHash: contentHash };
}

/**
 * Início de tentativa já persistido: decide a chave, grava `(chave, hash)` no storage e
 * devolve o estado. É o único ponto que grava — a tela só chama esta função e
 * `settleAttempt`, então não há como esquecer a persistência em um caminho.
 */
export function beginAttempt(
  state: IdempotencyState,
  request: TransactionRequest,
  store: PendingAttemptStore,
  createKey: KeyFactory = createUuid,
): IdempotencyState {
  const contentHash = transactionContentHash(request);
  const next = startAttempt(state, contentHash, createKey);
  store.write({ key: next.key, contentHash });
  return next;
}

/**
 * Fecha a tentativa conforme a resposta. `status` é o HTTP recebido; `null` = falha de
 * rede/timeout antes de qualquer resposta.
 *
 * - 201/200 (gravado/repetido) e 409 (chave presa a outro conteúdo) são DEFINITIVOS:
 *   apagam a tentativa pendente e a próxima usa chave nova;
 * - qualquer outro caso (rede, timeout, 5xx, 422, 429, 400, 401) MANTÉM a chave: o retry
 *   com o mesmo conteúdo precisa repetir a mesma chave. Em 422, editar o conteúdo muda o
 *   hash e `startAttempt` renova a chave sozinho.
 */
export function settleAttempt(
  state: IdempotencyState,
  status: number | null,
  store: PendingAttemptStore,
  createKey: KeyFactory = createUuid,
): IdempotencyState {
  if (status === 201 || status === 200 || status === 409) {
    store.clear();
    return { key: createKey(), attemptedHash: null };
  }
  return state;
}

/**
 * Estado inicial do formulário: adota a tentativa pendente, se houver. O hash salvo vira o
 * `attemptedHash`, então reenviar o MESMO conteúdo reusa a chave; mudar o conteúdo renova.
 */
export function restoreIdempotencyState(
  store: PendingAttemptStore,
  createKey: KeyFactory = createUuid,
): IdempotencyState {
  const pending = store.read();
  if (pending === null) {
    return newIdempotencyState(createKey);
  }
  return { key: pending.key, attemptedHash: pending.contentHash };
}

/**
 * Impressão canônica do conteúdo enviado: base do hash persistido. Comparada apenas entre
 * tentativas deste formulário (não precisa ser estável entre versões do app).
 */
function canonicalTransactionContent(request: TransactionRequest): string {
  const entries = request.entries
    .map((entry) => `${entry.accountId}|${entry.direction}|${entry.amountCents}`)
    .sort();
  return JSON.stringify({ description: request.description, entries });
}

/**
 * Hash do conteúdo, estável e síncrono (FNV-1a de 64 bits sobre UTF-8).
 *
 * Não é hash criptográfico: é detector de mudança, não prova de integridade. Uma colisão
 * faria o app reusar a chave com conteúdo diferente — o backend responde 409, que renova a
 * chave, então o pior caso é uma tentativa extra, nunca uma gravação dupla.
 */
export function transactionContentHash(request: TransactionRequest): string {
  const bytes = new TextEncoder().encode(canonicalTransactionContent(request));
  let hash = 0xcbf29ce484222325n;
  const prime = 0x100000001b3n;
  const mask = 0xffffffffffffffffn;
  for (const byte of bytes) {
    hash ^= BigInt(byte);
    hash = (hash * prime) & mask;
  }
  return `fnv1a64:${hash.toString(16).padStart(16, '0')}`;
}

/**
 * Acesso ao `sessionStorage` real, sempre dentro de try/catch: `getItem`/`setItem`/
 * `removeItem` podem lançar (modo privado, cota cheia, política do navegador) e a
 * propriedade global pode nem existir (SSR/testes em Node).
 */
function browserSessionStorage(): Storage | null {
  try {
    return typeof sessionStorage === 'undefined' ? null : sessionStorage;
  } catch {
    return null;
  }
}

function isPendingAttempt(value: unknown): value is PendingAttempt {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const record = value as Record<string, unknown>;
  return (
    typeof record.key === 'string' &&
    record.key.length > 0 &&
    typeof record.contentHash === 'string' &&
    record.contentHash.length > 0
  );
}

/**
 * Store real sobre `sessionStorage` (por aba), com toda falha de storage degradada para
 * "sem persistência". `getStorage` é injetável para o teste; em produção usa o global.
 */
export function createSessionPendingAttemptStore(
  getStorage: () => Storage | null = browserSessionStorage,
): PendingAttemptStore {
  return {
    read: () => {
      try {
        const storage = getStorage();
        const raw = storage?.getItem(PENDING_ATTEMPT_STORAGE_KEY) ?? null;
        if (raw === null) {
          return null;
        }
        const parsed: unknown = JSON.parse(raw);
        return isPendingAttempt(parsed) ? parsed : null;
      } catch {
        return null;
      }
    },
    write: (pending) => {
      try {
        getStorage()?.setItem(PENDING_ATTEMPT_STORAGE_KEY, JSON.stringify(pending));
      } catch {
        // Sem storage: seguir sem persistência é melhor do que quebrar o lançamento.
      }
    },
    clear: () => {
      try {
        getStorage()?.removeItem(PENDING_ATTEMPT_STORAGE_KEY);
      } catch {
        // idem: o registro órfão é inofensivo (hash não bate ⇒ chave nova).
      }
    },
  };
}
