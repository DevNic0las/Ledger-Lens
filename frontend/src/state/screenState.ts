/**
 * Decide o estado da tela a partir do que veio da chamada de sugestão.
 * É a única decisão que mereceu teste próprio: o resto da tela é desenho.
 *
 * Contrato do backend (TransactionController/SuggestionResponse, nunca alterado):
 * - 200 com { accountId: <uuid>, confidence: number } — há sugestão;
 * - 200 com { confidence: number } apenas — sem sugestão (abaixo do limiar de 0.5);
 * - qualquer 4xx/5xx (402/502 do problema em formato RFC 9457) — erro;
 * - falha de rede (backend de pé, erro de conexão) — erro.
 *
 * "Sugestão é proposta": o estado guarda a conta proposta, mas a tela permite trocar
 * pelo select em qualquer estado com resultado — nunca categorização automática.
 */

/** Resposta de POST /transactions/suggest-account. accountId é omitido quando não há sugestão. */
export type SuggestionResponseBody = {
  accountId?: unknown;
  confidence?: unknown;
};

export type SuggestionOutcome =
  | { kind: 'ok'; body: SuggestionResponseBody | null }
  | { kind: 'network' }
  | { kind: 'http'; status: number };

/** O que a tela desenha após a chamada. `error` cobre rede e 4xx/5xx, com retry. */
export type ScreenState =
  | { kind: 'suggestion'; accountId: string; confidence: number }
  | { kind: 'noSuggestion'; confidence: number | null }
  | { kind: 'error'; status: number | null };

const isUuid = (value: unknown): value is string =>
  typeof value === 'string' &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

const isConfidence = (value: unknown): value is number =>
  typeof value === 'number' && Number.isFinite(value) && value >= 0 && value <= 1;

export function decideScreenState(outcome: SuggestionOutcome): ScreenState {
  if (outcome.kind === 'network') {
    return { kind: 'error', status: null };
  }

  if (outcome.kind === 'http') {
    return { kind: 'error', status: outcome.status };
  }

  const body = outcome.body;
  if (body === null || typeof body !== 'object') {
    return { kind: 'error', status: null };
  }

  if (!isConfidence(body.confidence)) {
    return { kind: 'error', status: null };
  }

  if (isUuid(body.accountId)) {
    return { kind: 'suggestion', accountId: body.accountId, confidence: body.confidence };
  }

  // accountId ausente, de outro tipo ou um valor qualquer não-UUID: sem sugestão.
  return { kind: 'noSuggestion', confidence: body.confidence };
}
