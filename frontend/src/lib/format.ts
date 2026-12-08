import { formatCentsAsBrlInput } from './money';

/** Formatação só na exibição. Dinheiro trafega como long de centavos e aqui vira texto. */

/**
 * Centavos → "R$ 1.234,56" sem passar por ponto flutuante: a parte inteira e os centavos
 * são separados em `BigInt` (`formatCentsAsBrlInput`). Negativo fica "-R$ 123,45".
 */
export function formatCents(cents: number): string {
  if (!Number.isSafeInteger(cents)) {
    return String(cents);
  }
  const negative = cents < 0;
  const absolute = negative ? -cents : cents;
  return `${negative ? '-' : ''}R$ ${formatCentsAsBrlInput(absolute)}`;
}

/** Diferença com sinal explícito, para deixar claro o lado que falta: "+R$ 10,00". */
export function formatSignedCents(cents: number): string {
  if (!Number.isSafeInteger(cents)) {
    return String(cents);
  }
  if (cents > 0) {
    return `+${formatCents(cents)}`;
  }
  return formatCents(cents);
}

const dateFormatter = new Intl.DateTimeFormat('pt-BR', {
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
});

export function formatInstant(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return dateFormatter.format(date);
}

export function formatConfidence(confidence: number): string {
  return `${Math.round(confidence * 100)}%`;
}

const ACCOUNT_TYPE_LABEL: Record<string, string> = {
  ASSET: 'ativo',
  LIABILITY: 'passivo',
  EQUITY: 'patrimônio',
  REVENUE: 'receita',
  EXPENSE: 'despesa',
};

/** Tipo do plano de contas em português; tipo desconhecido aparece como veio. */
export function formatAccountType(type: string): string {
  return ACCOUNT_TYPE_LABEL[type] ?? type;
}

export function formatDirection(direction: 'DEBIT' | 'CREDIT'): string {
  return direction === 'DEBIT' ? 'Débito' : 'Crédito';
}
