import type { ImportLineType, ImportResponse } from '@/types';
import { formatCentsAsBrlInput } from '@/lib/money';

/**
 * Linha de revisão da importação: o corpo do contrato (§6.7) convertido para o formato de
 * edição do front — dinheiro em centavos (`long`), valor digitado em texto BRL e o aviso do
 * backend grudado na LINHA (não no índice), para sobreviver a remover/adcicionar linhas.
 */
export type FormLine = {
  key: string;
  date: string;
  description: string;
  amountText: string;
  /** `null` enquanto o texto está em branco ou não é um valor válido. */
  amountCents: number | null;
  type: ImportLineType;
  /** Saldo impresso no extrato, em centavos; `null` quando o print não mostrava saldo. */
  balanceCents: number | null;
  /** Mensagem do aviso do backend que cita esta linha, se houver. */
  warning: string | null;
};

/** Decimal JSON → centavos, com arredondamento único e teto de inteiro seguro. */
export function toCents(value: number): number | null {
  const cents = Math.round(value * 100);
  return Number.isSafeInteger(cents) ? cents : null;
}

/**
 * Converte a resposta de POST /imports em linhas editáveis. Linha com `type` fora de
 * `INCOME`/`EXPENSE` é descartada (o select não tem como representá-la); `amount` ilegível
 * vira linha vazia. O aviso é anexado pelo índice ORIGINAL; descartes deslocariam os índices
 * — cenário degenerado em que o aviso pode citar a vizinha, e a tela continua usável.
 */
export function linesFromResponse(response: ImportResponse): FormLine[] {
  const warningsByIndex = new Map<number, string>();
  for (const warning of response.warnings) {
    if (warning.index >= 0) {
      warningsByIndex.set(warning.index, warning.message);
    }
  }

  const lines: FormLine[] = [];
  response.lines.forEach((line, index) => {
    if (line.type !== 'INCOME' && line.type !== 'EXPENSE') {
      return;
    }
    const cents = typeof line.amount === 'number' && Number.isFinite(line.amount) ? toCents(line.amount) : null;
    lines.push({
      key: crypto.randomUUID(),
      date: line.date,
      description: line.description,
      amountText: cents === null ? '' : formatCentsAsBrlInput(cents),
      amountCents: cents,
      type: line.type,
      balanceCents: line.balance === null ? null : toCents(line.balance),
      warning: warningsByIndex.get(index) ?? null,
    });
  });
  return lines;
}

/** Linha nova do botão "+ Adicionar": vazia, sem aviso, com chave própria. */
export function createLine(type: ImportLineType): FormLine {
  return {
    key: crypto.randomUUID(),
    date: '',
    description: '',
    amountText: '',
    amountCents: null,
    type,
    balanceCents: null,
    warning: null,
  };
}

/** Totais da revisão, recalculados a cada edição; linha sem valor conta como zero. */
export function computeTotals(lines: FormLine[]): {
  incomeCents: number;
  expenseCents: number;
  differenceCents: number;
} {
  let incomeCents = 0;
  let expenseCents = 0;
  for (const line of lines) {
    const cents = line.amountCents ?? 0;
    if (line.type === 'INCOME') {
      incomeCents += cents;
    } else {
      expenseCents += cents;
    }
  }
  return { incomeCents, expenseCents, differenceCents: incomeCents - expenseCents };
}

export type ConferenceStatus =
  | { kind: 'noData'; indexes: number[] }
  | { kind: 'ok'; indexes: number[] }
  | { kind: 'mismatch'; indexes: number[] };

/**
 * Reexecuta no cliente a conferência de saldo do backend (§6.7): com saldo em todas as
 * linhas, compara saldo anterior ± valor linha a linha; faltando saldo, compara
 * `saldoInicial` (zero se omitido) + soma das movimentações com `saldoFinal`. Sem uma das
 * duas condições, não há como conferir (`noData`).
 */
export function conferenceStatus(
  lines: FormLine[],
  saldoInicialCents: number | null,
  saldoFinalCents: number | null,
): ConferenceStatus {
  if (lines.length === 0) {
    return { kind: 'noData', indexes: [] };
  }

  const allHaveBalance = lines.every((line) => line.balanceCents !== null);
  if (allHaveBalance) {
    let previous = saldoInicialCents;
    const mismatched: number[] = [];
    lines.forEach((line, index) => {
      if (previous !== null) {
        const amount = line.amountCents ?? 0;
        const expected = line.type === 'INCOME' ? previous + amount : previous - amount;
        if (expected !== line.balanceCents) {
          mismatched.push(index);
        }
      }
      previous = line.balanceCents;
    });
    return mismatched.length === 0
      ? { kind: 'ok', indexes: [] }
      : { kind: 'mismatch', indexes: mismatched };
  }

  if (saldoFinalCents === null) {
    return { kind: 'noData', indexes: [] };
  }
  let sum = 0;
  for (const line of lines) {
    const amount = line.amountCents ?? 0;
    sum += line.type === 'INCOME' ? amount : -amount;
  }
  const initial = saldoInicialCents ?? 0;
  return initial + sum === saldoFinalCents
    ? { kind: 'ok', indexes: [] }
    : { kind: 'mismatch', indexes: lines.map((_, index) => index) };
}
