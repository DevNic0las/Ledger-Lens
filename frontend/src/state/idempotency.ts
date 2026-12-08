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
 * 4. depois de 201/200 (sucesso) e depois de 409 (conflito), a chave é nova.
 *
 * "Conteúdo" é exatamente a identidade do backend: `description` byte a byte (sem trim)
 * e o MULTICONJUNTO de `(accountId, direction, amountCents)` — ordem das linhas não conta,
 * quantidade repetida conta.
 */

export type IdempotencyState = {
  /** Chave que a próxima tentativa envia no header `Idempotency-Key`. */
  key: string;
  /** Impressão do conteúdo da última tentativa; `null` = o formulário nunca tentou. */
  attemptedFingerprint: string | null;
};

export type KeyFactory = () => string;

/** Fonte real da chave: `crypto.randomUUID()` do navegador. */
export const createUuid: KeyFactory = () => crypto.randomUUID();

export function newIdempotencyState(createKey: KeyFactory = createUuid): IdempotencyState {
  return { key: createKey(), attemptedFingerprint: null };
}

/**
 * Estado a usar numa tentativa com este conteúdo.
 *
 * - nunca tentou, ou o conteúdo é o mesmo da última tentativa ⇒ reusa a chave;
 * - conteúdo diferente do que já foi tentado ⇒ chave nova.
 */
export function startAttempt(
  state: IdempotencyState,
  fingerprint: string,
  createKey: KeyFactory = createUuid,
): IdempotencyState {
  if (state.attemptedFingerprint === null || state.attemptedFingerprint === fingerprint) {
    return { key: state.key, attemptedFingerprint: fingerprint };
  }
  return { key: createKey(), attemptedFingerprint: fingerprint };
}

/** Depois de 201/200: a próxima transação é outra, então a chave é nova. */
export function afterSuccess(createKey: KeyFactory = createUuid): IdempotencyState {
  return { key: createKey(), attemptedFingerprint: null };
}

/** Depois de 409: a chave está presa a outro conteúdo; reenviar exige chave nova. */
export function afterConflict(createKey: KeyFactory = createUuid): IdempotencyState {
  return { key: createKey(), attemptedFingerprint: null };
}

/**
 * Impressão canônica do conteúdo enviado. É comparada apenas entre tentativas deste
 * formulário (não é hash nem precisa ser estável entre versões do app).
 */
export function transactionFingerprint(request: TransactionRequest): string {
  const entries = request.entries
    .map((entry) => `${entry.accountId}|${entry.direction}|${entry.amountCents}`)
    .sort();
  return JSON.stringify({ description: request.description, entries });
}
