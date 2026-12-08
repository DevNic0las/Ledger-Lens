/**
 * RFC 9457 (application/problem+json) mais os campos estáveis do contrato (§5):
 * `code` e `message`. O front decide por `code`; sem `code`, decide pelo `status`.
 */

export type ValidationIssue = {
  field?: string;
  message?: string;
};

export type Problem = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  message?: string;
  /** 422 TRANSACTION_ACCOUNT_NOT_FOUND: ids de contas citados que não existem. */
  missingAccountIds?: string[];
  /** 429 RATE_LIMITED: segundos até a próxima tentativa. */
  retryAfterSeconds?: number;
  /** 400 INVALID_REQUEST_BODY: violações de validação do corpo. */
  errors?: ValidationIssue[];
};

export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem | null;

  constructor(status: number, problem: Problem | null) {
    const detail = problemMessage(problem);
    super(detail ?? `O backend respondeu ${status}`);
    this.name = 'ApiError';
    this.status = status;
    this.problem = problem;
  }

  /** Código estável do problem+json, quando houver. */
  get code(): string | null {
    return problemCode(this.problem);
  }
}

/** Código estável do erro: é por ele (nunca pelo texto) que a tela decide. */
export function problemCode(problem: Problem | null): string | null {
  return problem?.code ?? null;
}

/** Mensagem legível do backend (`message`, com fallback para `detail`). */
export function problemMessage(problem: Problem | null): string | null {
  return problem?.message ?? problem?.detail ?? null;
}
