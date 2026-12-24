import { describe, expect, it } from 'vitest';
import {
  conferenceStatus,
  computeTotals,
  createLine,
  linesFromResponse,
  toCents,
  type FormLine,
} from './importReview';
import type { ImportResponse } from '@/types';

const line = (patch: Partial<FormLine>): FormLine => ({
  key: patch.key ?? `linha-${Math.random()}`,
  date: '2026-02-01',
  description: 'Pix',
  amountText: '100,00',
  amountCents: 10_000,
  type: 'INCOME',
  balanceCents: 1_100,
  warning: null,
  ...patch,
});

describe('linesFromResponse', () => {
  it('mapeia o corpo do contrato para linhas editáveis com avisos por índice', () => {
    const response: ImportResponse = {
      lines: [
        {
          date: '2026-02-01',
          description: 'Pix recebido',
          amount: 100.5,
          type: 'INCOME',
          balance: 1100.5,
        },
        { date: '2026-02-02', description: 'Compra', amount: 50, type: 'EXPENSE', balance: null },
      ],
      warnings: [{ index: 1, message: 'Balance does not match previous transactions' }],
    };

    const lines = linesFromResponse(response);

    expect(lines).toHaveLength(2);
    expect(lines[0].amountCents).toBe(10_050);
    expect(lines[0].balanceCents).toBe(110_050);
    expect(lines[0].amountText).toBe('100,50');
    expect(lines[0].warning).toBeNull();
    // O aviso fica grudado na LINHA, não no índice: sobrevive a remover/adcicionar linhas.
    expect(lines[1].warning).toBe('Balance does not match previous transactions');
  });

  it('descarta linha com type fora do contrato e mantém linha sem valor como vazia', () => {
    const lines = linesFromResponse({
      lines: [
        { date: '2026-02-01', description: 'Ok', amount: 10, type: 'INCOME', balance: null },
        { date: '2026-02-02', description: 'Sem valor', amount: undefined as never, type: 'EXPENSE', balance: null },
        { date: '2026-02-03', description: 'Tipo estranho', amount: 10, type: 'OUTRO' as never, balance: null },
      ],
      warnings: [],
    });

    expect(lines).toHaveLength(2);
    expect(lines[0].description).toBe('Ok');
    expect(lines[1].amountCents).toBeNull();
    expect(lines[1].amountText).toBe('');
    expect(lines[1].type).toBe('EXPENSE');
  });
});

describe('toCents', () => {
  it('converte decimal JSON em centavos sem ponto flutuante acumulado', () => {
    expect(toCents(100.5)).toBe(10_050);
    expect(toCents(0.1 + 0.2)).toBe(30);
    expect(toCents(0)).toBe(0);
  });
});

describe('computeTotals', () => {
  it('soma entradas e saídas e calcula a diferença; linha sem valor conta como zero', () => {
    const lines = [
      line({ type: 'INCOME', amountCents: 10_000 }),
      line({ type: 'EXPENSE', amountCents: 2_500 }),
      line({ type: 'INCOME', amountCents: null }),
    ];

    expect(computeTotals(lines)).toEqual({
      incomeCents: 10_000,
      expenseCents: 2_500,
      differenceCents: 7_500,
    });
  });
});

describe('conferenceStatus', () => {
  const comSaldo = (income: boolean, amountCents: number, balanceCents: number) =>
    line({
      type: income ? 'INCOME' : 'EXPENSE',
      amountCents,
      balanceCents,
      amountText: `${amountCents / 100},00`,
    });

  it('com saldo em todas as linhas, confere linha a linha', () => {
    const lines = [
      comSaldo(true, 10_000, 110_000), // 1000 + 100 = 1100 ✓
      comSaldo(false, 5_000, 104_000), // 1100 - 50 = 1050 ✗
    ];

    const result = conferenceStatus(lines, 100_000, null);

    expect(result.kind).toBe('mismatch');
    expect(result.indexes).toEqual([1]);
  });

  it('quando tudo fecha, devolve ok', () => {
    const lines = [
      comSaldo(true, 10_000, 110_000),
      comSaldo(false, 5_000, 105_000),
    ];

    expect(conferenceStatus(lines, 100_000, null)).toEqual({ kind: 'ok', indexes: [] });
  });

  it('sem saldo em alguma linha, confere pela soma com saldoFinal', () => {
    const lines = [
      line({ type: 'INCOME', amountCents: 10_000, balanceCents: null }),
      line({ type: 'EXPENSE', amountCents: 2_500, balanceCents: null }),
    ];

    const fecha = conferenceStatus(lines, 100_000, 107_500);
    expect(fecha).toEqual({ kind: 'ok', indexes: [] });

    const naoFecha = conferenceStatus(lines, 100_000, 100_000);
    expect(naoFecha).toEqual({ kind: 'mismatch', indexes: [0, 1] });
  });

  it('sem saldo e sem saldoFinal, não há como conferir', () => {
    const lines = [line({ type: 'INCOME', amountCents: 10_000, balanceCents: null })];

    expect(conferenceStatus(lines, null, null)).toEqual({ kind: 'noData', indexes: [] });
  });

  it('linha sem valor conta como zero na conferência por soma', () => {
    const lines = [
      line({ type: 'INCOME', amountCents: null, balanceCents: null }),
    ];

    expect(conferenceStatus(lines, 1_000, 1_000)).toEqual({ kind: 'ok', indexes: [] });
    expect(conferenceStatus(lines, 1_000, 2_000)).toEqual({
      kind: 'mismatch',
      indexes: [0],
    });
  });
});

describe('createLine', () => {
  it('nasce vazia, sem aviso e com chave própria', () => {
    const nova = createLine('EXPENSE');

    expect(nova.date).toBe('');
    expect(nova.description).toBe('');
    expect(nova.amountText).toBe('');
    expect(nova.amountCents).toBeNull();
    expect(nova.balanceCents).toBeNull();
    expect(nova.warning).toBeNull();
    expect(nova.type).toBe('EXPENSE');
    expect(nova.key.length).toBeGreaterThan(0);
  });
});
