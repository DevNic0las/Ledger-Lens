import { parseBrlToCents } from '@/lib/money';
import type { Direction, TransactionRequest, TransactionRequestEntry } from '@/types';

/**
 * Modelo do formulário "Lançar transação", puro e testável.
 *
 * O formulário segue o contrato à risca: NÃO impede enviar transação desbalanceada
 * (é o que demonstra o 422 TRANSACTION_UNBALANCED da API) nem valor zero/negativo
 * (é o que demonstra o 422 TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE). Só bloqueia o que
 * não dá para representar no contrato: descrição em branco, linha sem conta escolhida
 * e valor que não é um número em reais.
 */

export type FormEntry = {
  /** Chave de renderização (React) — nunca vai no request. */
  key: string;
  /** `''` = conta ainda não escolhida. */
  accountId: string;
  direction: Direction;
  /** Valor como o usuário digitou, em reais ("1.234,56"). Vira centavos só no envio. */
  amountText: string;
};

export type FormTotals = {
  debitCents: number;
  creditCents: number;
  /** débitos − créditos; `0` quando fecha. */
  differenceCents: number;
  balanced: boolean;
};

/** Violação de uma linha: `field` diz qual controle destacar na tela. */
export type EntryIssue = { entryKey: string; field: 'account' | 'amount'; message: string };

export type BuildRequestResult =
  | { kind: 'ok'; request: TransactionRequest }
  | { kind: 'invalid'; descriptionError: string | null; entryIssues: EntryIssue[] };

/** Quantidade máxima de linhas na demo (evita poluir a tela; não é limite do contrato). */
export const MAX_ENTRIES = 8;
export const MAX_DESCRIPTION_LENGTH = 200;

let entryCounter = 0;

/** Cria uma linha nova. `createKey` injetável para deixar o teste determinístico. */
export function createEntry(direction: Direction, createKey: () => string = () => crypto.randomUUID()): FormEntry {
  entryCounter += 1;
  return {
    key: `entry-${entryCounter}-${createKey()}`,
    accountId: '',
    direction,
    amountText: '',
  };
}

/** Linha de abertura do formulário: um débito e um crédito, o par básico da dupla entrada. */
export function initialEntries(createKey?: () => string): FormEntry[] {
  return [createEntry('DEBIT', createKey), createEntry('CREDIT', createKey)];
}

/** Soma em centavos, ignorando linhas cujo valor ainda não é número. */
export function computeTotals(entries: FormEntry[]): FormTotals {
  let debitCents = 0;
  let creditCents = 0;
  for (const entry of entries) {
    const parsed = parseBrlToCents(entry.amountText);
    if (parsed.kind !== 'ok') {
      continue;
    }
    if (entry.direction === 'DEBIT') {
      debitCents += parsed.cents;
    } else {
      creditCents += parsed.cents;
    }
  }
  const differenceCents = debitCents - creditCents;
  return { debitCents, creditCents, differenceCents, balanced: differenceCents === 0 };
}

/**
 * Valida e converte o formulário no corpo de POST /transactions.
 *
 * A descrição é enviada EXATAMENTE como digitada (sem trim): a identidade da
 * idempotência do backend compara byte a byte, e o retry precisa repetir o mesmo corpo.
 */
export function buildTransactionRequest(description: string, entries: FormEntry[]): BuildRequestResult {
  const descriptionError =
    description.trim() === ''
      ? 'Descreva a transação.'
      : description.length > MAX_DESCRIPTION_LENGTH
        ? `A descrição aceita no máximo ${MAX_DESCRIPTION_LENGTH} caracteres.`
        : null;

  const entryIssues: EntryIssue[] = [];
  const requestEntries: TransactionRequestEntry[] = [];

  for (const [index, entry] of entries.entries()) {
    const label = `Linha ${index + 1}`;
    if (entry.accountId === '') {
      entryIssues.push({ entryKey: entry.key, field: 'account', message: `${label}: escolha a conta.` });
      continue;
    }
    const parsed = parseBrlToCents(entry.amountText);
    if (parsed.kind === 'empty') {
      entryIssues.push({ entryKey: entry.key, field: 'amount', message: `${label}: informe o valor.` });
      continue;
    }
    if (parsed.kind === 'invalid') {
      entryIssues.push({ entryKey: entry.key, field: 'amount', message: `${label}: ${parsed.reason}` });
      continue;
    }
    requestEntries.push({
      accountId: entry.accountId,
      direction: entry.direction,
      amountCents: parsed.cents,
    });
  }

  if (requestEntries.length === 0 && entryIssues.length === 0) {
    entryIssues.push({
      entryKey: entries[0]?.key ?? '',
      field: 'account',
      message: 'Adicione ao menos um lançamento.',
    });
  }

  if (descriptionError !== null || entryIssues.length > 0) {
    return { kind: 'invalid', descriptionError, entryIssues };
  }

  return {
    kind: 'ok',
    request: { description, entries: requestEntries },
  };
}

/**
 * Aviso (não bloqueante) de linha que tende a virar 422: valor não positivo.
 * É apenas um aviso — enviar é permitido de propósito, para demonstrar a API.
 */
export function entryWarning(entry: FormEntry): string | null {
  const parsed = parseBrlToCents(entry.amountText);
  if (parsed.kind === 'ok' && parsed.cents <= 0) {
    return 'A API exige valor > 0 — enviar assim demonstra o 422.';
  }
  return null;
}

/** A sugestão pode ser aplicada nesta linha? Não sobrescreve a conta já escolhida pelo usuário. */
export function canApplyAccountToLine(entry: FormEntry, accountId: string): boolean {
  return entry.accountId !== accountId;
}

/** Aplica a conta sugerida à linha, preservando o resto do conteúdo. */
export function applyAccountToEntry(entry: FormEntry, accountId: string): FormEntry {
  return entry.accountId === accountId ? entry : { ...entry, accountId };
}

/** Descrição pronta para a chamada de sugestão (trim: a API não precisa dos espaços das pontas). */
export function suggestionDescription(description: string): string {
  return description.trim().slice(0, MAX_DESCRIPTION_LENGTH);
}
