import type { Account, AccountPage, TransactionPage } from './types';
import { ApiError, type Problem } from './errors';

/**
 * URL base da API, vinda de variável de ambiente do build (VITE_API_URL).
 * Vazia em dev: o proxy do Vite encaminha /accounts e /transactions para o backend.
 * Em produção (Render), aponte para a URL pública da API.
 */
const API_URL: string = import.meta.env.VITE_API_URL ?? '';

export type Credentials = { username: string; password: string };

let currentCredentials: Credentials | null = null;
let onUnauthorized: (() => void) | null = null;

/**
 * Registra as credenciais da sessão, em memória só: nenhum localStorage, sessionStorage
 * ou cookie. Recarregar a aba volta ao login — é o comportamento contratado, não um bug.
 */
export function setCredentials(credentials: Credentials): void {
  currentCredentials = credentials;
}

/** Descarta as credenciais (logout ou 401 no meio da sessão). */
export function clearCredentials(): void {
  currentCredentials = null;
}

export function hasCredentials(): boolean {
  return currentCredentials !== null;
}

/** Callback executado em qualquer 401 depois do login: desloga a sessão. */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  onUnauthorized = handler;
}

function authorizationHeader(): Record<string, string> {
  if (currentCredentials === null) {
    return {};
  }
  const encoded = btoa(`${currentCredentials.username}:${currentCredentials.password}`);
  return { Authorization: `Basic ${encoded}` };
}

function url(path: string): string {
  return `${API_URL}${path}`;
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

async function assertOk(response: Response): Promise<void> {
  if (response.ok) {
    return;
  }
  if (response.status === 401 && currentCredentials !== null && onUnauthorized !== null) {
    onUnauthorized();
  }
  throw new ApiError(response.status, await parseProblem(response));
}

/** Retry-After do 429 (rate limit), em segundos. */
export function retryAfterOf(error: unknown): number | null {
  if (error instanceof ApiError && error.status === 429 && error.problem !== null) {
    const seconds = (error.problem as Problem & { retryAfterSeconds?: unknown }).retryAfterSeconds;
    return typeof seconds === 'number' ? seconds : null;
  }
  return null;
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

/**
 * Valida o login: endpoint protegido e leve (`GET /accounts` com página de 1). 200 entra;
 * 401 é credencial errada; 429 é rate limit (a mensagem usa o Retry-After).
 *
 * <p>O header `WWW-Authenticate` do 401 é removido pelo proxy do Vite (vite.config.ts):
 * com ele, o Chrome abre o popup nativo de autenticação e o `fetch` nunca entrega o 401
 * ao app. Sem ele, o app recebe o 401 e mostra "Usuário ou senha inválidos".
 */
export async function login(credentials: Credentials): Promise<void> {
  const encoded = btoa(`${credentials.username}:${credentials.password}`);
  const response = await fetch(url('/accounts?page=0&size=1'), {
    headers: { Authorization: `Basic ${encoded}` },
  });
  await assertOk(response);
}

/** GET /accounts?page&size — paginação OFFSET. Fora da faixa o backend responde 400. */
export async function fetchAccountPage(page: number, size: number): Promise<AccountPage> {
  const response = await fetch(url(`/accounts?page=${page}&size=${size}`), {
    headers: authorizationHeader(),
  });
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

function toDirection(value: unknown): 'DEBIT' | 'CREDIT' | null {
  return value === 'DEBIT' || value === 'CREDIT' ? value : null;
}

function toEntry(value: unknown): { id: string; accountId: string; direction: 'DEBIT' | 'CREDIT'; amountCents: number } | null {
  if (!isRecord(value) || !isUuid(value.accountId) || typeof value.amountCents !== 'number') {
    return null;
  }
  const direction = toDirection(value.direction);
  if (direction === null || !isUuid(value.id)) {
    return null;
  }
  return { id: value.id, accountId: value.accountId, direction, amountCents: value.amountCents };
}

function toTransaction(value: unknown): TransactionPage['items'][number] | null {
  if (!isRecord(value) || !isUuid(value.id) || typeof value.occurredAt !== 'string' || !Array.isArray(value.entries)) {
    return null;
  }
  const entries = value.entries.map(toEntry).filter((entry): entry is NonNullable<ReturnType<typeof toEntry>> => entry !== null);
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
  const response = await fetch(url(`/transactions${query}`), {
    headers: authorizationHeader(),
  });
  await assertOk(response);
  const body: unknown = await readJson(response);
  if (!isRecord(body) || !Array.isArray(body.items)) {
    throw new Error('GET /transactions não devolveu o envelope esperado');
  }
  const items = body.items.map(toTransaction).filter((tx): tx is NonNullable<ReturnType<typeof toTransaction>> => tx !== null);
  const nextCursor = typeof body.nextCursor === 'string' && body.nextCursor.length > 0 ? body.nextCursor : null;
  return { items, nextCursor };
}

/**
 * POST /transactions/suggest-account. Nunca grava. Erro de rede e 4xx/5xx são
 * resultados esperados da tela.
 */
export type SuggestionOutcome =
  | { kind: 'ok'; accountId: string | null; confidence: number }
  | { kind: 'network' }
  | { kind: 'http'; status: number };

export async function suggestAccount(description: string): Promise<SuggestionOutcome> {
  let response: Response;
  try {
    response = await fetch(url('/transactions/suggest-account'), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...authorizationHeader() },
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
