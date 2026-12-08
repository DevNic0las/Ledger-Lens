/**
 * Decisão da sugestão de conta (POST /transactions/suggest-account, contrato §6.6).
 *
 * Regras decididas com o usuário:
 * - descrição vazia (ou só espaços) NUNCA chama a API;
 * - 200 com `accountId` ⇒ sugestão utilizável, com confiança;
 * - 200 sem `accountId` (abaixo do limiar, ex.: `{"confidence":0.0}`) ⇒ "sem sugestão",
 *   sem bloquear o formulário;
 * - 502 `SUGGESTION_PROVIDER_UNAVAILABLE`, 429 e falha de rede ⇒ "sugestão indisponível",
 *   também sem bloquear;
 * - nunca aplicar sozinho: a sugestão é uma proposta que o usuário aplica a uma linha.
 */

/** O que a tela desenha no painel de sugestão. Espelha o caso real da resposta. */
export type SuggestionView =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'suggested'; accountId: string; confidence: number }
  | { kind: 'none'; confidence: number | null }
  | { kind: 'unavailable'; reason: 'provider' | 'rateLimited' | 'network' | 'http'; status: number | null };

/** Resposta crua de POST /transactions/suggest-account, já parseada defensivamente. */
export type SuggestionBody = {
  accountId?: unknown;
  confidence?: unknown;
};

export type SuggestOutcome =
  | { kind: 'ok'; body: SuggestionBody | null }
  | { kind: 'network' }
  | { kind: 'http'; status: number; code?: string | null };

/** Mínimo de caracteres para valer a pena chamar a API (mesmo limite de 200 do backend no máximo). */
export const MIN_SUGGEST_DESCRIPTION_LENGTH = 1;
export const MAX_SUGGEST_DESCRIPTION_LENGTH = 200;

const isUuid = (value: unknown): value is string =>
  typeof value === 'string' &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

const isConfidence = (value: unknown): value is number =>
  typeof value === 'number' && Number.isFinite(value) && value >= 0 && value <= 1;

/**
 * A descrição justifica uma chamada? Vazio/só espaços não chama; acima do limite do
 * backend (200) também não — evitaria um 400 previsível.
 */
export function shouldSuggest(description: string): boolean {
  const length = description.trim().length;
  return length >= MIN_SUGGEST_DESCRIPTION_LENGTH && length <= MAX_SUGGEST_DESCRIPTION_LENGTH;
}

/** Traduz o resultado da API no estado que a tela desenha. */
export function decideSuggestion(outcome: SuggestOutcome): SuggestionView {
  if (outcome.kind === 'network') {
    return { kind: 'unavailable', reason: 'network', status: null };
  }

  if (outcome.kind === 'http') {
    if (outcome.status === 502) {
      return { kind: 'unavailable', reason: 'provider', status: 502 };
    }
    if (outcome.status === 429) {
      return { kind: 'unavailable', reason: 'rateLimited', status: 429 };
    }
    return { kind: 'unavailable', reason: 'http', status: outcome.status };
  }

  const body = outcome.body;
  if (body === null || typeof body !== 'object') {
    return { kind: 'unavailable', reason: 'http', status: 200 };
  }

  if (!isConfidence(body.confidence)) {
    return { kind: 'unavailable', reason: 'http', status: 200 };
  }

  if (isUuid(body.accountId)) {
    return { kind: 'suggested', accountId: body.accountId, confidence: body.confidence };
  }

  return { kind: 'none', confidence: body.confidence };
}

/** Texto curto da sugestão para o cabeçalho do painel. */
export function suggestionHeadline(view: SuggestionView): string | null {
  switch (view.kind) {
    case 'suggested':
      return `Sugestão de conta (${Math.round(view.confidence * 100)}%)`;
    case 'none':
      return 'Sem sugestão acima do limiar';
    case 'unavailable':
      return view.reason === 'rateLimited'
        ? 'Sugestão indisponível (rate limit)'
        : 'Sugestão indisponível';
    case 'idle':
    case 'loading':
      return null;
  }
}

/** `true` quando a sugestão pode ser aplicada a uma linha do formulário. */
export function canApplySuggestion(view: SuggestionView): boolean {
  return view.kind === 'suggested';
}
