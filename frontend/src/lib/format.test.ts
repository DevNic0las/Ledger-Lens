import { describe, expect, it } from 'vitest';
import {
  formatAccountType,
  formatCents,
  formatConfidence,
  formatDirection,
  formatInstant,
  formatSignedCents,
} from './format';

describe('formatCents', () => {
  it('formata centavos como reais', () => {
    expect(formatCents(12345)).toBe('R$ 123,45');
  });

  it('formata negativos com sinal antes do R$', () => {
    expect(formatCents(-12345)).toBe('-R$ 123,45');
  });

  it('mantém centavos baixos', () => {
    expect(formatCents(1)).toBe('R$ 0,01');
    expect(formatCents(99)).toBe('R$ 0,99');
  });

  it('zero é R$ 0,00', () => {
    expect(formatCents(0)).toBe('R$ 0,00');
  });

  it('usa ponto de milhar e não perde centavos em valores grandes', () => {
    expect(formatCents(100_000_000)).toBe('R$ 1.000.000,00');
    expect(formatCents(123_456_789)).toBe('R$ 1.234.567,89');
  });
});

describe('formatSignedCents', () => {
  it('mostra o sinal positivo explicitamente e preserva o negativo', () => {
    expect(formatSignedCents(1000)).toBe('+R$ 10,00');
    expect(formatSignedCents(-1000)).toBe('-R$ 10,00');
    expect(formatSignedCents(0)).toBe('R$ 0,00');
  });
});

describe('formatInstant', () => {
  it('formata ISO 8601 em dia/mês/ano hora:minuto', () => {
    expect(formatInstant('2026-12-05T18:30:00Z')).toMatch(/05\/12\/2026/);
  });

  it('devolve o texto original quando não é data', () => {
    expect(formatInstant('não é data')).toBe('não é data');
  });
});

describe('formatConfidence', () => {
  it('multiplica por 100 e arredonda', () => {
    expect(formatConfidence(0.95)).toBe('95%');
    expect(formatConfidence(0.4)).toBe('40%');
    expect(formatConfidence(0)).toBe('0%');
    expect(formatConfidence(0.975)).toBe('98%');
  });
});

describe('formatAccountType / formatDirection', () => {
  it('traduz os tipos do plano de contas', () => {
    expect(formatAccountType('ASSET')).toBe('ativo');
    expect(formatAccountType('EXPENSE')).toBe('despesa');
    expect(formatAccountType('REVENUE')).toBe('receita');
  });

  it('mantém tipo desconhecido como veio', () => {
    expect(formatAccountType('OUTRO')).toBe('OUTRO');
  });

  it('traduz a direção do lançamento', () => {
    expect(formatDirection('DEBIT')).toBe('Débito');
    expect(formatDirection('CREDIT')).toBe('Crédito');
  });
});
