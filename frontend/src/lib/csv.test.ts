import { describe, expect, it } from 'vitest';
import { buildStatementCsv, formatCentsAsCsvValue } from './csv';

const line = (patch: Partial<{
  date: string;
  description: string;
  amountCents: number | null;
  type: string;
}> = {}) => ({
  date: '2026-02-01',
  description: 'Pix recebido',
  amountCents: 100_50,
  type: 'INCOME',
  ...patch,
});

describe('formatCentsAsCsvValue', () => {
  it('usa vírgula decimal e nenhum separador de milhar', () => {
    expect(formatCentsAsCsvValue(100_50)).toBe('100,50');
    expect(formatCentsAsCsvValue(1_234_567)).toBe('12345,67');
    expect(formatCentsAsCsvValue(5)).toBe('0,05');
    expect(formatCentsAsCsvValue(-10_00)).toBe('-10,00');
    expect(formatCentsAsCsvValue(0)).toBe('0,00');
  });
});

describe('buildStatementCsv', () => {
  it('separa campos com ponto e vírgula na ordem data;descricao;valor;tipo', () => {
    const csv = buildStatementCsv(
      [line(), line({ date: '2026-02-02', description: 'Compra', amountCents: 2_500, type: 'EXPENSE' })],
      { header: false },
    );

    expect(csv.slice(1)).toBe('2026-02-01;Pix recebido;100,50;Entrada\n2026-02-02;Compra;25,00;Saída');
  });

  it('exporta a coluna tipo como Entrada/Saída, não como os valores do contrato', () => {
    const rows = buildStatementCsv(
      [line({ type: 'INCOME' }), line({ type: 'EXPENSE' }), line({ type: 'OUTRO' })],
      { header: false },
    ).slice(1).split('\n');

    expect(rows[0].endsWith('Entrada')).toBe(true);
    expect(rows[1].endsWith('Saída')).toBe(true);
    // Tipo desconhecido passa como veio, sem inventar rótulo.
    expect(rows[2].endsWith('OUTRO')).toBe(true);
  });

  it('começa com BOM UTF-8 para o Excel reconhecer o encoding', () => {
    const csv = buildStatementCsv([line()], { header: true });

    expect(csv.charCodeAt(0)).toBe(0xfeff);
  });

  it('inclui o cabeçalho data;descricao;valor;tipo quando pedido', () => {
    const csv = buildStatementCsv([line()], { header: true });

    expect(csv.slice(1)).toBe('data;descricao;valor;tipo\n2026-02-01;Pix recebido;100,50;Entrada');
  });

  it('deixa a célula do valor vazia quando a linha não tem valor', () => {
    const csv = buildStatementCsv([line({ amountCents: null })], { header: false });

    expect(csv.slice(1)).toBe('2026-02-01;Pix recebido;;Entrada');
  });

  it('escapa descrição com separador, aspas ou quebra de linha', () => {
    const csv = buildStatementCsv(
      [line({ description: 'Pix; "urgente"\ne special' })],
      { header: false },
    );

    expect(csv.slice(1)).toBe('2026-02-01;"Pix; ""urgente""\ne special";100,50;Entrada');
  });

  it('mantém o acento de "Saída" após o BOM UTF-8', () => {
    const csv = buildStatementCsv([line({ type: 'EXPENSE' })], { header: false });

    expect(csv.slice(1)).toBe('2026-02-01;Pix recebido;100,50;Saída');
    expect(csv.charCodeAt(0)).toBe(0xfeff);
  });
});
