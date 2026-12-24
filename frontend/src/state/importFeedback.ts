import type { Problem } from '@/errors';

/**
 * Traduz o erro de `POST /imports` (§6.7) em feedback de tela.
 *
 * Mesma regra do `postFeedback`: decidir pelo `code` do problem+json (§5.1) e, sem `code`,
 * pelo status (§5.2). O JSX só desenha o que vier daqui.
 */

export type ImportFeedbackKind =
  | 'network'
  | 'emptyFile'
  | 'tooLarge'
  | 'unsupportedType'
  | 'invalidExtraction'
  | 'usageLimit'
  | 'providerUnavailable'
  | 'providerTimeout'
  | 'unauthorized'
  | 'unexpected';

export type ImportFeedback = {
  kind: ImportFeedbackKind;
  /** Status HTTP da resposta; `null` só quando não houve resposta (falha de rede). */
  httpStatus: number | null;
  /** `code` estável do problem+json, quando o backend mandou. */
  code: string | null;
  title: string;
  message: string;
  /** 429 LIMITE_DE_USO: segundos de espera (header Retry-After ou campo do corpo). */
  retryAfterSeconds: number | null;
};

function feedback(
  kind: ImportFeedbackKind,
  httpStatus: number | null,
  fields: Partial<Omit<ImportFeedback, 'kind' | 'httpStatus'>> = {},
): ImportFeedback {
  return {
    kind,
    httpStatus,
    code: fields.code ?? null,
    title: fields.title ?? '',
    message: fields.message ?? '',
    retryAfterSeconds: fields.retryAfterSeconds ?? null,
  };
}

/** Texto do badge com o diagnóstico cru da API (ex.: `HTTP 429 · LIMITE_DE_USO`). */
export function importBadgeLabel(value: ImportFeedback): string {
  if (value.httpStatus === null) {
    return 'sem resposta HTTP';
  }
  return value.code === null ? `HTTP ${value.httpStatus}` : `HTTP ${value.httpStatus} · ${value.code}`;
}

/**
 * @param status status HTTP da resposta (`null` = falha de rede antes da resposta)
 * @param problem corpo problem+json, quando o Content-Type era o esperado
 */
export function importErrorFeedback(
  status: number | null,
  problem: Problem | null,
): ImportFeedback {
  if (status === null) {
    return feedback('network', null, {
      title: 'Falha de rede',
      message: 'Não foi possível falar com o backend. A imagem não foi enviada; tente de novo.',
    });
  }

  const code = problem?.code ?? null;
  const retryAfterSeconds =
    typeof problem?.retryAfterSeconds === 'number' ? problem.retryAfterSeconds : null;

  // Contrato §5.1: o `code` é a decisão primária.
  switch (code) {
    case 'ARQUIVO_VAZIO':
      return feedback('emptyFile', status, {
        code,
        title: 'Arquivo vazio',
        message: 'O arquivo enviado está vazio. Escolha a imagem do extrato de novo.',
      });
    case 'ARQUIVO_MUITO_GRANDE':
      return feedback('tooLarge', status, {
        code,
        title: 'Arquivo grande demais',
        message: 'A imagem passou de 5 MB. Envie um print menor ou comprima o arquivo.',
      });
    case 'FORMATO_NAO_SUPORTADO':
      return feedback('unsupportedType', status, {
        code,
        title: 'Formato não suportado',
        message: 'Só são aceitas imagens PNG, JPEG ou WebP.',
      });
    case 'EXTRACAO_INVALIDA':
      return feedback('invalidExtraction', status, {
        code,
        title: 'Imagem ilegível',
        message: 'Não foi possível ler as linhas do extrato. Tente um print mais nítido.',
      });
    case 'LIMITE_DE_USO':
      return feedback('usageLimit', status, {
        code,
        title: 'Limite de uso atingido',
        message:
          retryAfterSeconds === null
            ? 'Muitas importações em pouco tempo. Aguarde antes de tentar de novo.'
            : `Muitas importações em pouco tempo. Aguarde ${retryAfterSeconds}s e tente de novo.`,
        retryAfterSeconds,
      });
    case 'PROVEDOR_INDISPONIVEL':
      return feedback('providerUnavailable', status, {
        code,
        title: 'Serviço de leitura indisponível',
        message: 'O serviço de leitura de extrato falhou. Tente de novo em instantes.',
      });
    case 'TEMPO_LIMITE_EXCEDIDO':
      return feedback('providerTimeout', status, {
        code,
        title: 'Serviço de leitura lento',
        message: 'A leitura do extrato demorou demais e foi abortada. Tente de novo.',
      });
    default:
      break;
  }

  // Sem `code`: contrato §5.2 manda decidir pelo status.
  if (status === 401) {
    return feedback('unauthorized', status, {
      code,
      title: 'Sessão expirada',
      message: 'A importação exige login (fora do modo demo). Entre de novo.',
    });
  }
  if (status === 429) {
    return feedback('usageLimit', status, {
      code,
      title: 'Limite de uso atingido',
      message:
        retryAfterSeconds === null
          ? 'Muitas importações em pouco tempo. Aguarde antes de tentar de novo.'
          : `Muitas importações em pouco tempo. Aguarde ${retryAfterSeconds}s e tente de novo.`,
      retryAfterSeconds,
    });
  }
  if (status === 502) {
    return feedback('providerUnavailable', status, {
      code,
      title: 'Serviço de leitura indisponível',
      message: 'O serviço de leitura de extrato falhou. Tente de novo em instantes.',
    });
  }
  if (status === 504) {
    return feedback('providerTimeout', status, {
      code,
      title: 'Serviço de leitura lento',
      message: 'A leitura do extrato demorou demais e foi abortada. Tente de novo.',
    });
  }
  if (status >= 500) {
    return feedback('unexpected', status, {
      code,
      title: 'Erro no backend',
      message:
        problem?.message ?? problem?.detail ?? `O backend respondeu ${status}.`,
    });
  }
  return feedback('unexpected', status, {
    code,
    title: 'Resposta inesperada',
    message: problem?.message ?? problem?.detail ?? `O backend respondeu ${status}.`,
  });
}
