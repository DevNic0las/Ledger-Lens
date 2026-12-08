import type { Problem } from '@/errors';
import type { Transaction } from '@/types';

/**
 * Traduz o resultado de `POST /transactions` em feedback de tela.
 *
 * O contrato (§5.1) é explícito: decidir pelo `code` do problem+json, nunca pelo texto.
 * Sem `code` (§5.2), decidir pelo status. Este módulo é a única regra de decisão —
 * o JSX só desenha o que vier daqui. Todo caso carrega `httpStatus` e `code` para a
 * tela exibir o diagnóstico cru da API (o diferencial da demo).
 */

export type PostFeedbackKind =
  | 'created'
  | 'replayed'
  | 'keyConflict'
  | 'unbalanced'
  | 'accountNotFound'
  | 'amountNotPositive'
  | 'tooFewEntries'
  | 'rateLimited'
  | 'invalidRequest'
  | 'malformedRequest'
  | 'missingHeader'
  | 'unauthorized'
  | 'badRequest'
  | 'providerProblem'
  | 'serverError'
  | 'network'
  | 'unexpected';

export type PostFeedback = {
  kind: PostFeedbackKind;
  /** Status HTTP da resposta; `null` só quando não houve resposta (falha de rede). */
  httpStatus: number | null;
  /** `code` estável do problem+json, quando o backend mandou. */
  code: string | null;
  /** Título curto para o cabeçalho do feedback. */
  title: string;
  /** Explicação para o usuário. */
  message: string;
  /** Transação devolvida: 201 (gravada agora) ou 200 (original da chave repetida). */
  transaction: Transaction | null;
  /** 422 TRANSACTION_ACCOUNT_NOT_FOUND: ids ausentes, para destacar no formulário. */
  missingAccountIds: string[];
  /** 429: segundos de espera (header Retry-After ou campo retryAfterSeconds). */
  retryAfterSeconds: number | null;
};

const MISSING_ACCOUNTS_PLACEHOLDER = 'Sem os ids das contas na resposta.';

function feedback(
  kind: PostFeedbackKind,
  httpStatus: number | null,
  fields: Partial<Omit<PostFeedback, 'kind' | 'httpStatus'>> = {},
): PostFeedback {
  return {
    kind,
    httpStatus,
    code: fields.code ?? null,
    title: fields.title ?? '',
    message: fields.message ?? '',
    transaction: fields.transaction ?? null,
    missingAccountIds: fields.missingAccountIds ?? [],
    retryAfterSeconds: fields.retryAfterSeconds ?? null,
  };
}

/**
 * Resultado de sucesso (201/200). `status` decide o texto: 200 é a MESMA transação
 * original devolvida para a chave repetida — a tela precisa mostrar a original,
 * não fingir que gravou de novo.
 */
export function successFeedback(
  httpStatus: number,
  transaction: Transaction | null,
  replayed: boolean,
): PostFeedback {
  return feedback(replayed ? 'replayed' : 'created', httpStatus, {
    title: replayed ? 'Esta transação já havia sido registrada' : 'Lançamento registrado',
    message: replayed
      ? 'O backend reconheceu a Idempotency-Key e devolveu a transação original (HTTP 200). Nada foi gravado de novo.'
      : 'Transação e lançamentos gravados atomicamente (HTTP 201).',
    transaction,
  });
}

/**
 * Converte um erro de `POST /transactions` em feedback.
 *
 * @param status status HTTP da resposta (`null` = falha de rede antes da resposta)
 * @param problem corpo problem+json, quando o Content-Type era o esperado
 */
export function errorFeedback(status: number | null, problem: Problem | null): PostFeedback {
  if (status === null) {
    return feedback('network', null, {
      title: 'Falha de rede',
      message:
        'Não foi possível falar com o backend. A chave de idempotência foi mantida: tentar de novo com o mesmo conteúdo é seguro.',
    });
  }

  const code = problem?.code ?? null;
  const backendMessage = problem?.message ?? problem?.detail ?? null;

  // Contrato §5.1: o `code` é a decisão primária.
  switch (code) {
    case 'IDEMPOTENCY_KEY_CONFLICT':
      return feedback('keyConflict', status, {
        code,
        title: 'Conflito de chave de idempotência',
        message:
          'Esta Idempotency-Key já foi usada com um conteúdo diferente. A chave foi renovada: reenviar agora cria um novo lançamento.',
      });
    case 'TRANSACTION_UNBALANCED':
      return feedback('unbalanced', status, {
        code,
        title: 'Débitos ≠ créditos',
        message:
          'A soma dos débitos não é igual à soma dos créditos. Ajuste os lançamentos para que fechem (ou envie assim de novo para ver o 422 da API).',
      });
    case 'TRANSACTION_ACCOUNT_NOT_FOUND': {
      const missing = Array.isArray(problem?.missingAccountIds)
        ? problem.missingAccountIds.filter((id): id is string => typeof id === 'string')
        : [];
      return feedback('accountNotFound', status, {
        code,
        title: 'Conta inexistente',
        message:
          missing.length > 0
            ? `O backend não encontrou ${missing.length} conta(s) citada(s) na transação: ${missing.join(', ')}.`
            : MISSING_ACCOUNTS_PLACEHOLDER,
        missingAccountIds: missing,
      });
    }
    case 'TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE':
      return feedback('amountNotPositive', status, {
        code,
        title: 'Valor precisa ser positivo',
        message: 'Todo lançamento precisa de valor maior que zero (amountCents > 0).',
      });
    case 'TRANSACTION_TOO_FEW_ENTRIES':
      return feedback('tooFewEntries', status, {
        code,
        title: 'Lançamentos insuficientes',
        message: 'Uma transação de dupla entrada exige no mínimo dois lançamentos.',
      });
    case 'RATE_LIMITED':
      return feedback('rateLimited', status, {
        code,
        title: 'Muitas requisições',
        message:
          'A cota do rate limit estourou. Aguarde antes de tentar de novo — o app não repete sozinho.',
        retryAfterSeconds:
          typeof problem?.retryAfterSeconds === 'number' ? problem.retryAfterSeconds : null,
      });
    case 'INVALID_REQUEST_BODY':
      return feedback('invalidRequest', status, {
        code,
        title: 'Pedido inválido',
        message: backendMessage ?? 'O backend recusou o corpo da requisição (campo inválido).',
      });
    case 'MALFORMED_REQUEST_BODY':
      return feedback('malformedRequest', status, {
        code,
        title: 'Corpo malformado',
        message: backendMessage ?? 'O JSON enviado não pôde ser interpretado pelo backend.',
      });
    case 'MISSING_HEADER':
      return feedback('missingHeader', status, {
        code,
        title: 'Header obrigatório ausente',
        message: backendMessage ?? 'O backend exige o header Idempotency-Key.',
      });
    case 'UNAUTHORIZED':
      return feedback('unauthorized', status, {
        code,
        title: 'Sessão expirada',
        message: 'A credencial não é mais válida. Entre de novo.',
      });
    default:
      break;
  }

  // Sem `code`: contrato §5.2 manda decidir pelo status.
  if (status === 401) {
    return feedback('unauthorized', status, {
      code,
      title: 'Sessão expirada',
      message: 'A credencial não é mais válida. Entre de novo.',
    });
  }
  if (status === 429) {
    return feedback('rateLimited', status, {
      code,
      title: 'Muitas requisições',
      message: 'A cota do rate limit estourou. Aguarde antes de tentar de novo.',
      retryAfterSeconds:
        typeof problem?.retryAfterSeconds === 'number' ? problem.retryAfterSeconds : null,
    });
  }
  if (status === 400) {
    return feedback('badRequest', status, {
      code,
      title: 'Requisição inválida',
      message: backendMessage ?? 'O backend respondeu 400 sem detalhar o motivo.',
    });
  }
  if (status === 409) {
    return feedback('keyConflict', status, {
      code,
      title: 'Conflito',
      message: backendMessage ?? 'O backend respondeu 409.',
    });
  }
  if (status >= 500) {
    return feedback(status === 502 ? 'providerProblem' : 'serverError', status, {
      code,
      title: status === 502 ? 'Serviço indisponível' : 'Erro no backend',
      message: backendMessage ?? `O backend respondeu ${status}.`,
    });
  }
  return feedback('unexpected', status, {
    code,
    title: 'Resposta inesperada',
    message: backendMessage ?? `O backend respondeu ${status}.`,
  });
}

/** Texto do badge que mostra o diagnóstico cru da API (`HTTP 422 · TRANSACTION_UNBALANCED`). */
export function httpBadgeLabel(feedbackValue: PostFeedback): string {
  if (feedbackValue.httpStatus === null) {
    return 'sem resposta HTTP';
  }
  return feedbackValue.code === null
    ? `HTTP ${feedbackValue.httpStatus}`
    : `HTTP ${feedbackValue.httpStatus} · ${feedbackValue.code}`;
}

/** `true` quando a resposta é sucesso (201 gravado / 200 repetido). */
export function isSuccessFeedback(value: PostFeedback): boolean {
  return value.kind === 'created' || value.kind === 'replayed';
}

/** `true` quando a tela deve sugerir reenviar com a chave renovada (409). */
export function requiresFreshKey(value: PostFeedback): boolean {
  return value.kind === 'keyConflict';
}
