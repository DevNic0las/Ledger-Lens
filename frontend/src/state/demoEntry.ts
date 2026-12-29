import { ApiError } from '@/errors';
import type { DemoAccess } from './demoAccess';

/** Tempo máximo para validar a API e a credencial antes de pedir retry. */
export const DEMO_ENTRY_TIMEOUT_MS = 15_000;

export type DemoEntryFailure =
  | { kind: 'missing-config' }
  | { kind: 'network' }
  | { kind: 'timeout' }
  | { kind: 'unauthorized' }
  | { kind: 'rate-limited'; retryAfterSeconds: number | null }
  | { kind: 'http'; status: number }
  | { kind: 'unknown' };

export type DemoEntryResult =
  | { kind: 'ready' }
  | { kind: 'failed'; failure: DemoEntryFailure };

export type DemoEntryLogin = (
  credentials: { username: string; password: string },
  signal: AbortSignal,
) => Promise<void>;

export function demoEntryMessage(failure: DemoEntryFailure): string {
  switch (failure.kind) {
    case 'missing-config':
      return 'Demo não configurada neste build. Preencha VITE_DEMO_MODE=true, VITE_DEMO_USER e VITE_DEMO_PASSWORD e gere o build de novo.';
    case 'network':
      return 'Não foi possível falar com a API. Confira se o backend está no ar e se VITE_API_URL está correto.';
    case 'timeout':
      return 'A API demorou para responder. Tente novamente.';
    case 'unauthorized':
      return 'A API recusou a credencial de demo. Confira VITE_DEMO_USER e VITE_DEMO_PASSWORD.';
    case 'rate-limited':
      return failure.retryAfterSeconds !== null
        ? `Muitas tentativas de acesso. Aguarde ${failure.retryAfterSeconds}s e tente de novo.`
        : 'Muitas tentativas de acesso. Aguarde alguns segundos e tente de novo.';
    case 'http':
      return `A API respondeu com erro (HTTP ${failure.status}). Confira se o backend está no ar e se VITE_API_URL está correto.`;
    case 'unknown':
      return 'Não foi possível iniciar a demo. Tente novamente.';
  }
}

/**
 * Valida a configuração, chama a API com a credencial pública de demo e só devolve `ready`
 * quando o login confirma. Falhas viram um motivo tipado para a tela mostrar sem formulário.
 */
export async function openDemoEntry(
  access: DemoAccess,
  loginRequest: DemoEntryLogin,
  options: { timeoutMs?: number } = {},
): Promise<DemoEntryResult> {
  if (!access.enabled) {
    return { kind: 'failed', failure: { kind: 'missing-config' } };
  }

  const timeoutMs = options.timeoutMs ?? DEMO_ENTRY_TIMEOUT_MS;
  const controller = new AbortController();
  let timedOut = false;
  let timer: ReturnType<typeof setTimeout> | undefined;

  const timeout = new Promise<never>((_, reject) => {
    timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
      reject(new Error('Demo entry timed out'));
    }, timeoutMs);
  });

  try {
    await Promise.race([
      loginRequest({ username: access.username, password: access.password }, controller.signal),
      timeout,
    ]);
    return { kind: 'ready' };
  } catch (error) {
    if (timedOut) {
      return { kind: 'failed', failure: { kind: 'timeout' } };
    }
    return { kind: 'failed', failure: classifyDemoEntryError(error) };
  } finally {
    if (timer !== undefined) {
      clearTimeout(timer);
    }
  }
}

function classifyDemoEntryError(error: unknown): DemoEntryFailure {
  if (error instanceof ApiError) {
    if (error.status === 401) {
      return { kind: 'unauthorized' };
    }
    if (error.status === 429) {
      return {
        kind: 'rate-limited',
        retryAfterSeconds: error.problem?.retryAfterSeconds ?? null,
      };
    }
    return { kind: 'http', status: error.status };
  }
  if (error instanceof TypeError) {
    return { kind: 'network' };
  }
  return { kind: 'unknown' };
}
