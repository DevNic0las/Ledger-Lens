import type { Account, AccountPage, ImportResponse, Transaction, TransactionPage, TransactionRequest } from './types';
import { ApiError, type Problem } from './errors';
import type { SuggestOutcome, SuggestionBody } from './state/suggestion';

/**
 * URL base da API, vinda de variável de ambiente do build (VITE_API_URL).
 * Vazia em dev: o proxy do Vite encaminha /accounts e /transactions para o backend.
 * Em produção (Cloudflare Pages), aponte para a URL pública da API no Render.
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

/**
 * Corpo de erro RFC 9457 (§5). Só é lido quando o Content-Type é o problem+json;
 * o 500 legado (§5.2) vem em application/json e fica como `null` — a tela decide pelo status.
 */
async function parseProblem(response: Response): Promise<Problem | null> {
  const contentType = response.headers.get('content-type') ?? '';
  if (!contentType.includes('application/problem+json')) {
    return null;
  }
  try {
    const body: unknown = await response.json();
    if (!isRecord(body)) {
      return null;
    }
    const problem: Problem = {
      type: typeof body.type === 'string' ? body.type : undefined,
      title: typeof body.title === 'string' ? body.title : undefined,
      status: typeof body.status === 'number' ? body.status : undefined,
      detail: typeof body.detail === 'string' ? body.detail : undefined,
      code: typeof body.code === 'string' ? body.code : undefined,
      message: typeof body.message === 'string' ? body.message : undefined,
      missingAccountIds: Array.isArray(body.missingAccountIds)
        ? body.missingAccountIds.filter((id): id is string => typeof id === 'string')
        : undefined,
      retryAfterSeconds:
        typeof body.retryAfterSeconds === 'number' ? body.retryAfterSeconds : undefined,
      errors: Array.isArray(body.errors)
        ? body.errors
            .filter(isRecord)
            .map((issue) => ({
              field: typeof issue.field === 'string' ? issue.field : undefined,
              message: typeof issue.message === 'string' ? issue.message : undefined,
            }))
        : undefined,
    };
    return problem.title !== undefined || problem.detail !== undefined || problem.code !== undefined
      ? problem
      : null;
  } catch {
    return null;
  }
}

/** `Retry-After` (segundos) do 429 — header exposto pelo CORS no contrato (§3). */
function retryAfterFromHeader(response: Response): number | null {
  const raw = response.headers.get('Retry-After');
  if (raw === null) {
    return null;
  }
  const seconds = Number.parseInt(raw, 10);
  return Number.isFinite(seconds) && seconds >= 0 ? seconds : null;
}

async function assertOk(response: Response): Promise<void> {
  if (response.ok) {
    return;
  }
  if (response.status === 401 && currentCredentials !== null && onUnauthorized !== null) {
    onUnauthorized();
  }
  const problem = await parseProblem(response);
  // O header Retry-After é a fonte canônica do 429 (§7); o campo do corpo é fallback.
  const retryAfterSeconds = retryAfterFromHeader(response);
  const enriched =
    response.status === 429 && retryAfterSeconds !== null
      ? { ...(problem ?? {}), retryAfterSeconds: problem?.retryAfterSeconds ?? retryAfterSeconds }
      : problem;
  throw new ApiError(response.status, enriched);
}

/** Retry-After do 429 (rate limit), em segundos. */
export function retryAfterOf(error: unknown): number | null {
  if (error instanceof ApiError && error.status === 429 && error.problem !== null) {
    const seconds = error.problem.retryAfterSeconds;
    return typeof seconds === 'number' ? seconds : null;
  }
  return null;
}

function toAccount(value: unknown): Account | null {
  if (!isRecord(value)) {
    return null;
  }
  const { id, name, currency, type, balanceCents } = value;
  if (typeof id !== 'string' || typeof name !== 'string') {
    return null;
  }
  return {
    id,
    name,
    currency: typeof currency === 'string' ? currency : '',
    type: typeof type === 'string' ? type : '',
    // §6.1: `balanceCents` vem em cada item de GET /accounts, inclusive 0. Um backend
    // anterior ao contrato omite o campo; nesse caso a tela mostra "—" em vez de mentir.
    balanceCents:
      typeof balanceCents === 'number' && Number.isSafeInteger(balanceCents) ? balanceCents : null,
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
export async function login(
  credentials: Credentials,
  options: { signal?: AbortSignal } = {},
): Promise<void> {
  const encoded = btoa(`${credentials.username}:${credentials.password}`);
  const response = await fetch(url('/accounts?page=0&size=1'), {
    headers: { Authorization: `Basic ${encoded}` },
    signal: options.signal,
  });
  await assertOk(response);
}

/** GET /accounts?page&size — paginação OFFSET com saldo derivado por item (§6.1). */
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

function toEntry(
  value: unknown,
): { id: string; accountId: string; direction: 'DEBIT' | 'CREDIT'; amountCents: number } | null {
  if (!isRecord(value) || !isUuid(value.accountId) || typeof value.amountCents !== 'number') {
    return null;
  }
  const direction = toDirection(value.direction);
  if (direction === null || !isUuid(value.id)) {
    return null;
  }
  return { id: value.id, accountId: value.accountId, direction, amountCents: value.amountCents };
}

type Entry = NonNullable<ReturnType<typeof toEntry>>;

function toTransaction(value: unknown): Transaction | null {
  if (
    !isRecord(value) ||
    !isUuid(value.id) ||
    typeof value.occurredAt !== 'string' ||
    !Array.isArray(value.entries)
  ) {
    return null;
  }
  const entries = value.entries
    .map(toEntry)
    .filter((entry): entry is Entry => entry !== null);
  return {
    id: value.id,
    occurredAt: value.occurredAt,
    description: typeof value.description === 'string' ? value.description : '',
    entries,
  };
}

/**
 * GET /transactions?cursor&limit&accountId — keyset, ordem desc por occurred_at (§6.4).
 * `nextCursor` ausente = fim do extrato (o campo é omitido, não vem null).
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
  const items = body.items
    .map(toTransaction)
    .filter((tx): tx is Transaction => tx !== null);
  const nextCursor =
    typeof body.nextCursor === 'string' && body.nextCursor.length > 0 ? body.nextCursor : null;
  return { items, nextCursor };
}

/** Resultado de POST /transactions: 201 gravado agora, 200 repetição idempotente (§6.5). */
export type PostTransactionResult = {
  /** 201 ou 200 — qualquer outro status vira `ApiError`. */
  status: number;
  /** `true` quando o backend devolveu a transação original de uma chave repetida. */
  replayed: boolean;
  transaction: Transaction | null;
};

/**
 * POST /transactions — grava a transação e os lançamentos atomicamente.
 *
 * A `Idempotency-Key` é obrigatória (§6.5) e quem a gera é este front. O corpo é enviado
 * EXATAMENTE como montado: `description` sem trim, porque a identidade da idempotência
 * compara os bytes; um retry precisa repetir o mesmo corpo e a mesma chave.
 */
export async function postTransaction(
  request: TransactionRequest,
  idempotencyKey: string,
): Promise<PostTransactionResult> {
  const response = await fetch(url('/transactions'), {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': idempotencyKey,
      ...authorizationHeader(),
    },
    body: JSON.stringify(request),
  });
  await assertOk(response);
  const body: unknown = await readJson(response);
  return {
    status: response.status,
    replayed: response.status === 200,
    transaction: toTransaction(body),
  };
}

/**
 * POST /transactions/suggest-account (§6.6). Consulta, não grava. Erro de rede e
 * 4xx/5xx são resultados esperados da tela e NÃO bloqueiam o formulário.
 */
export async function suggestAccount(description: string): Promise<SuggestOutcome> {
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
    if (response.status === 401 && currentCredentials !== null && onUnauthorized !== null) {
      onUnauthorized();
    }
    const problem = await parseProblem(response);
    return { kind: 'http', status: response.status, code: problem?.code ?? null };
  }

  const body: unknown = await readJson(response);
  const parsed: SuggestionBody | null = isRecord(body)
    ? {
        accountId: body.accountId,
        confidence: body.confidence,
      }
    : null;
  return { kind: 'ok', body: parsed };
}

/** Teto do §6.7: 5 MB por arquivo de importação, validado também no cliente. */
export const IMPORT_MAX_FILE_BYTES = 5 * 1024 * 1024;

/** Tipos de imagem que o backend tem extrator para atender (§6.7). */
const IMPORT_CONTENT_TYPES = new Set(['image/png', 'image/jpeg', 'image/webp']);

export function isImportContentType(contentType: string): boolean {
  return IMPORT_CONTENT_TYPES.has(contentType);
}

/** Centavos → decimal com ponto, sem ponto flutuante (`105050` → `"1050.50"`). */
function centsToDecimalParam(cents: number): string {
  const negative = cents < 0;
  const absolute = (negative ? -cents : cents).toString().padStart(3, '0');
  const integerPart = absolute.slice(0, -2);
  return `${negative ? '-' : ''}${integerPart}.${absolute.slice(-2)}`;
}

function toImportType(value: unknown): 'INCOME' | 'EXPENSE' | null {
  return value === 'INCOME' || value === 'EXPENSE' ? value : null;
}

function toImportLine(value: unknown): { line: ImportResponse['lines'][number] } | null {
  if (!isRecord(value) || typeof value.amount !== 'number' || !Number.isFinite(value.amount)) {
    return null;
  }
  const type = toImportType(value.type);
  if (type === null) {
    return null;
  }
  return {
    line: {
      date: typeof value.date === 'string' ? value.date : '',
      description: typeof value.description === 'string' ? value.description : '',
      amount: value.amount,
      type,
      balance: typeof value.balance === 'number' && Number.isFinite(value.balance) ? value.balance : null,
    },
  };
}

/**
 * POST /imports (§6.7) — multipart com a imagem do extrato e saldos opcionais.
 *
 * A resposta é stateless (nada é gravado no backend). No modo demo o POST é público;
 * quando há credencial em memória ela vai junto, então a mesma tela funciona nos dois
 * modos sem precisar saber em qual o backend está.
 */
export async function importStatement(
  file: File,
  options: { saldoInicialCents?: number; saldoFinalCents?: number } = {},
): Promise<ImportResponse> {
  const form = new FormData();
  form.append('file', file);
  if (options.saldoInicialCents !== undefined) {
    form.append('saldoInicial', centsToDecimalParam(options.saldoInicialCents));
  }
  if (options.saldoFinalCents !== undefined) {
    form.append('saldoFinal', centsToDecimalParam(options.saldoFinalCents));
  }

  const response = await fetch(url('/imports'), {
    method: 'POST',
    headers: authorizationHeader(),
    body: form,
  });
  await assertOk(response);

  const body: unknown = await readJson(response);
  if (!isRecord(body) || !Array.isArray(body.lines) || !Array.isArray(body.warnings)) {
    throw new Error('POST /imports não devolveu o envelope esperado');
  }
  const lines = body.lines
    .map(toImportLine)
    .filter((parsed): parsed is NonNullable<ReturnType<typeof toImportLine>> => parsed !== null)
    .map((parsed) => parsed.line);
  const warnings = body.warnings
    .filter(isRecord)
    .filter((warning) => typeof warning.message === 'string')
    .map((warning) => ({
      index: typeof warning.index === 'number' ? warning.index : -1,
      message: typeof warning.message === 'string' ? warning.message : '',
    }));
  return { lines, warnings };
}
