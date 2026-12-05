/**
 * Cliente HTTP do LedgerLens. Sem biblioteca: fetch é suficiente.
 * Em dev o Vite encaminha /accounts e /transactions para localhost:8080 (vite.config.ts),
 * então a chamada é relativa à própria origem e não depende de CORS no backend.
 *
 * Contrato (branch feat/transactions-filter-by-account do backend):
 * - GET /accounts?page&size → {items, page, size, total} (OFFSET; size default 50, teto 200)
 * - GET /transactions?cursor&limit&accountId → {items, nextCursor?} (keyset; nextCursor é
 *   omitido do JSON quando não há mais páginas; limit default 25, teto 100)
 * - POST /transactions/suggest-account → {accountId?, confidence} (accountId omitido sem sugestão)
 * - Erros 4xx/5xx vêm em RFC 9457 (application/problem+json)
 * - Dinheiro é long de centavos; formatação acontece só na exibição (lib/format.ts)
 */

export type Account = {
  id: string;
  name: string;
  currency: string;
  type: string;
};

export type AccountPage = {
  items: Account[];
  page: number;
  size: number;
  total: number;
};

export type Direction = 'DEBIT' | 'CREDIT';

export type Entry = {
  id: string;
  accountId: string;
  direction: Direction;
  amountCents: number;
};

export type Transaction = {
  id: string;
  occurredAt: string;
  description: string;
  entries: Entry[];
};

export type TransactionPage = {
  items: Transaction[];
  nextCursor: string | null;
};

/** RFC 9457 (application/problem+json). */
export type Problem = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
};

export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem | null;

  constructor(status: number, problem: Problem | null) {
    const detail = problem?.detail ? `: ${problem.detail}` : '';
    super(problem?.title ?? `O backend respondeu ${status}${detail}`);
    this.name = 'ApiError';
    this.status = status;
    this.problem = problem;
  }
}

async function parseProblem(response: Response): Promise<Problem | null> {
  const contentType = response.headers.get('content-type') ?? '';
  if (!contentType.includes('application/problem+json')) {
    return null;
  }
  try {
    const body: unknown = await response.json();
    if (body === null || typeof body !== 'object') {
      return null;
    }
    const problem = body as Problem;
    return typeof problem.title === 'string' || typeof problem.detail === 'string' ? problem : null;
  } catch {
    return null;
  }
}

/** Lança ApiError com o problem+json lido quando a resposta não é 2xx. */
async function assertOk(response: Response): Promise<void> {
  if (response.ok) {
    return;
  }
  throw new ApiError(response.status, await parseProblem(response));
}

async function readJson(response: Response): Promise<unknown> {
  try {
    return await response.json();
  } catch {
    return null;
  }
}

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null;

const isUuid = (value: unknown): value is string =>
  typeof value === 'string' &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

function toAccount(value: unknown): Account | null {
  if (!isRecord(value)) {
    return null;
  }
  const { id, name, currency, type } = value;
  if (typeof id !== 'string' || typeof name !== 'string') {
    return null;
  }
  return {
    id,
    name,
    currency: typeof currency === 'string' ? currency : '',
    type: typeof type === 'string' ? type : '',
  };
}

/** GET /accounts?page&size — paginação OFFSET. Fora da faixa o backend responde 400. */
export async function fetchAccountPage(page: number, size: number): Promise<AccountPage> {
  const response = await fetch(`/accounts?page=${page}&size=${size}`);
  await assertOk(response);
  const body: unknown = await readJson(response);
  if (!isRecord(body) || !Array.isArray(body.items)) {
    throw new Error('GET /accounts não devolveu o envelope esperado');
  }
  const items = body.items.map(toAccount).filter((account): account is Account => account !== null);
  return {
    items,
    page: typeof body.page === 'number' ? body.page : page,
    size: typeof body.size === 'number' ? body.size : size,
    total: typeof body.total === 'number' ? body.total : items.length,
  };
}

function toDirection(value: unknown): Direction | null {
  return value === 'DEBIT' || value === 'CREDIT' ? value : null;
}

function toEntry(value: unknown): Entry | null {
  if (!isRecord(value) || !isUuid(value.accountId) || typeof value.amountCents !== 'number') {
    return null;
  }
  const direction = toDirection(value.direction);
  if (direction === null || !isUuid(value.id)) {
    return null;
  }
  return { id: value.id, accountId: value.accountId, direction, amountCents: value.amountCents };
}

function toTransaction(value: unknown): Transaction | null {
  if (!isRecord(value) || !isUuid(value.id) || typeof value.occurredAt !== 'string' || !Array.isArray(value.entries)) {
    return null;
  }
  const entries = value.entries.map(toEntry).filter((entry): entry is Entry => entry !== null);
  return {
    id: value.id,
    occurredAt: value.occurredAt,
    description: typeof value.description === 'string' ? value.description : '',
    entries,
  };
}

/**
 * GET /transactions?cursor&limit&accountId — keyset, ordem desc por occurred_at.
 * nextCursor é null tanto quando o campo não veio (fim do extrato) quanto quando veio vazio.
 */
export async function fetchTransactions(options: {
  cursor?: string | null;
  limit?: number;
  accountId?: string | null;
}): Promise<TransactionPage> {
  const params = new URLSearchParams();
  if (options.cursor) {
    params.set('cursor', options.cursor);
  }
  if (options.limit !== undefined) {
    params.set('limit', String(options.limit));
  }
  if (options.accountId) {
    params.set('accountId', options.accountId);
  }
  const query = params.size > 0 ? `?${params.toString()}` : '';
  const response = await fetch(`/transactions${query}`);
  await assertOk(response);
  const body: unknown = await readJson(response);
  if (!isRecord(body) || !Array.isArray(body.items)) {
    throw new Error('GET /transactions não devolveu o envelope esperado');
  }
  const items = body.items.map(toTransaction).filter((tx): tx is Transaction => tx !== null);
  const nextCursor = typeof body.nextCursor === 'string' && body.nextCursor.length > 0 ? body.nextCursor : null;
  return { items, nextCursor };
}

/**
 * POST /transactions/suggest-account. Nunca grava. Erro de rede e 4xx/5xx são
 * resultados esperados da tela (a tela decide o que mostrar).
 */
export type SuggestionOutcome =
  | { kind: 'ok'; accountId: string | null; confidence: number }
  | { kind: 'network' }
  | { kind: 'http'; status: number };

export async function suggestAccount(description: string): Promise<SuggestionOutcome> {
  let response: Response;
  try {
    response = await fetch('/transactions/suggest-account', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ description }),
    });
  } catch {
    return { kind: 'network' };
  }
  if (!response.ok) {
    return { kind: 'http', status: response.status };
  }
  const body: unknown = await readJson(response);
  if (!isRecord(body) || typeof body.confidence !== 'number') {
    return { kind: 'http', status: response.status };
  }
  return {
    kind: 'ok',
    accountId: isUuid(body.accountId) ? body.accountId : null,
    confidence: body.confidence,
  };
}
