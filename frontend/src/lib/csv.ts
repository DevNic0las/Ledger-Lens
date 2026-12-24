/**
 * CSV genérico da revisão de importação: `data;descricao;valor;tipo`.
 *
 * - Valor em centavos → vírgula decimal, SEM separador de milhar (planilha não agrupa);
 * - BOM UTF-8 no início, para o Excel abrir acentos sem corromper;
 * - Campos com `;`, aspas ou quebra de linha são escapados no padrão RFC 4180
 *   (aspas duplas envolvendo o campo e aspas internas dobradas).
 */

export type CsvLine = {
  date: string;
  description: string;
  amountCents: number | null;
  type: string;
};

export const CSV_HEADER = 'data;descricao;valor;tipo';

/**
 * Rótulo da coluna tipo no CSV: "Entrada"/"Saída" para o que a planilha lê, enquanto o
 * contrato e o estado interno continuam com `INCOME`/`EXPENSE`. Tipo desconhecido passa
 * como veio. O BOM UTF-8 é o que garante o acento de "Saída" no Excel.
 */
const TYPE_LABEL: Record<string, string> = {
  INCOME: 'Entrada',
  EXPENSE: 'Saída',
};

export function formatImportTypeLabel(type: string): string {
  return TYPE_LABEL[type] ?? type;
}

export function formatCentsAsCsvValue(cents: number): string {
  if (!Number.isSafeInteger(cents)) {
    return String(cents);
  }
  const negative = cents < 0;
  // "5" → "005" → "0,05": o padStart garante os dois dígitos decimais.
  const absolute = (negative ? -cents : cents).toString().padStart(3, '0');
  return `${negative ? '-' : ''}${absolute.slice(0, -2)},${absolute.slice(-2)}`;
}

function escapeCsvField(value: string): string {
  return /[";\n]/.test(value) ? `"${value.replaceAll('"', '""')}"` : value;
}

export function buildStatementCsv(lines: CsvLine[], options: { header: boolean }): string {
  const rows: string[] = [];
  if (options.header) {
    rows.push(CSV_HEADER);
  }
  for (const line of lines) {
    rows.push(
      [
        escapeCsvField(line.date),
        escapeCsvField(line.description),
        line.amountCents === null ? '' : formatCentsAsCsvValue(line.amountCents),
        escapeCsvField(formatImportTypeLabel(line.type)),
      ].join(';'),
    );
  }
  return `\uFEFF${rows.join('\n')}`;
}
