import type { SuggestionOutcome, SuggestionResponseBody } from './state/screenState';

/**
 * Cliente HTTP. Sem biblioteca: fetch é suficiente para dois endpoints.
 * Em dev o Vite encaminha /accounts e /transactions para localhost:8080 (vite.config.ts),
 * então a chamada é relativa à própria origem e não depende de CORS no backend.
 */

export type Account = {
  id: string;
  name: string;
  currency: string;
  type: string;
};

async function readJson(response: Response): Promise<unknown> {
  try {
    return await response.json();
  } catch {
    // 200 com corpo vazio ou não-JSON: tratado como formato inesperado.
    return null;
  }
}

export async function fetchAccounts(): Promise<Account[]> {
  const response = await fetch('/accounts');
  if (!response.ok) {
    throw new Error(`GET /accounts respondeu ${response.status}`);
  }
  const body: unknown = await readJson(response);
  if (!Array.isArray(body)) {
    throw new Error('GET /accounts não devolveu uma lista');
  }
  return body.filter(
    (account): account is Account =>
      typeof account === 'object' &&
      account !== null &&
      typeof (account as Account).id === 'string' &&
      typeof (account as Account).name === 'string',
  );
}

/**
 * Chama POST /transactions/suggest-account e traduz a resposta para um SuggestionOutcome,
 * sem lançar: erro de rede e status 4xx/5xx são resultados esperados da tela.
 */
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

  const body = (await readJson(response)) as SuggestionResponseBody | null;
  return { kind: 'ok', body };
}
