import { describe, expect, it } from 'vitest';
import { formatCents, formatInstant, formatConfidence } from './format';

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
  });
});
