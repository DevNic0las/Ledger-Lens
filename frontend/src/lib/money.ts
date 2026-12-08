/**
 * Dinheiro SEMPRE em centavos inteiros — o contrato (§4) usa `long` e proíbe `double`.
 * Este módulo concentra a única aritmética de dinheiro do front:
 *
 * - `parseBrlToCents`: texto digitado pelo usuário → centavos, com `BigInt` (nada de
 *   `parseFloat` acumulando erro de ponto flutuante);
 * - `formatCentsAsBrlInput`: centavos → texto no formato brasileiro (para inputs e testes).
 *
 * Formatos aceitos (e nada além): "1.234,56", "1234,56", "1234,5", "0", "-10,00".
 * O ponto é SEMPRE separador de milhar; a vírgula é SEMPRE o separador decimal.
 * Por isso "1.23" é inválido (ambíguo) e "1234.56" também — melhor recusar do que
 * interpretar errado um valor monetário.
 */

/** Teto defensivo: R$ 90 bilhões. Mantém somas de linhas dentro de Number.MAX_SAFE_INTEGER. */
export const MAX_ABS_CENTS = 9_000_000_000_000;

const GROUPED_OR_PLAIN = /^([+-]?)((?:\d{1,3}(?:\.\d{3})+)|(?:\d+))(?:,(\d{1,2}))?$/;

export type MoneyParse =
  | { kind: 'empty' }
  | { kind: 'invalid'; reason: string }
  | { kind: 'ok'; cents: number };

/**
 * Converte texto em reais para centavos.
 *
 * - "1.234,56" → 123456
 * - "1234,56" → 123456
 * - "1234,5"  → 123450
 * - "-10,00"  → -1000
 * - ""        → `empty` (ainda não é erro: o campo está em branco)
 * - "1.23"    → `invalid` (ponto é milhar, não decimal)
 */
export function parseBrlToCents(input: string): MoneyParse {
  const trimmed = input.trim();
  if (trimmed === '') {
    return { kind: 'empty' };
  }

  const match = GROUPED_OR_PLAIN.exec(trimmed);
  if (match === null) {
    return { kind: 'invalid', reason: 'Use o formato 1.234,56 (ponto de milhar, vírgula decimal).' };
  }

  const sign = match[1] === '-' ? -1n : 1n;
  const integerDigits = match[2].replaceAll('.', '');
  // Grupo ausente → "00"; "5" → "50"; "56" → "56".
  const fractionDigits = (match[3] ?? '').padEnd(2, '0');

  let cents: bigint;
  try {
    cents = sign * (BigInt(integerDigits) * 100n + BigInt(fractionDigits));
  } catch {
    return { kind: 'invalid', reason: 'Valor fora do intervalo aceito.' };
  }

  const absolute = cents < 0n ? -cents : cents;
  if (absolute > BigInt(MAX_ABS_CENTS)) {
    return { kind: 'invalid', reason: 'Valor acima do limite aceito.' };
  }

  return { kind: 'ok', cents: Number(cents) };
}

/** Atalho para o formulário: centavos quando o texto é um valor válido, senão `null`. */
export function parseCentsOrNull(input: string): number | null {
  const parsed = parseBrlToCents(input);
  return parsed.kind === 'ok' ? parsed.cents : null;
}

/**
 * Centavos → texto brasileiro para edição/exibição: 123456 → "1.234,56"; -5 → "-0,05".
 * Aritmética em `BigInt` para não depender do arredondamento de ponto flutuante.
 */
export function formatCentsAsBrlInput(cents: number): string {
  if (!Number.isSafeInteger(cents)) {
    throw new RangeError('cents precisa ser inteiro seguro');
  }
  const value = BigInt(cents);
  const negative = value < 0n;
  const absolute = negative ? -value : value;
  const integerPart = absolute / 100n;
  const fractionPart = absolute % 100n;
  const grouped = integerPart.toString().replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  const sign = negative ? '-' : '';
  return `${sign}${grouped},${fractionPart.toString().padStart(2, '0')}`;
}
