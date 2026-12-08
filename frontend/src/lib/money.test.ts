import { describe, expect, it } from 'vitest';
import { formatCentsAsBrlInput, parseBrlToCents, parseCentsOrNull } from './money';

describe('parseBrlToCents', () => {
  it('aceita os formatos combinados com o usuário', () => {
    expect(parseBrlToCents('1.234,56')).toEqual({ kind: 'ok', cents: 123456 });
    expect(parseBrlToCents('1234,56')).toEqual({ kind: 'ok', cents: 123456 });
    expect(parseBrlToCents('1234,5')).toEqual({ kind: 'ok', cents: 123450 });
    expect(parseBrlToCents('10')).toEqual({ kind: 'ok', cents: 1000 });
    expect(parseBrlToCents('0')).toEqual({ kind: 'ok', cents: 0 });
    expect(parseBrlToCents('0,09')).toEqual({ kind: 'ok', cents: 9 });
  });

  it('aceita milhar grande e sinal negativo', () => {
    expect(parseCentsOrNull('1.000.000,00')).toBe(100_000_000);
    expect(parseCentsOrNull('-10,00')).toBe(-1000);
    expect(parseCentsOrNull('+2,50')).toBe(250);
  });

  it('não acumula erro de ponto flutuante em somas de centavos', () => {
    // 0,10 + 0,20 em double daria 0.30000000000000004; em centavos é exatamente 30.
    const first = parseCentsOrNull('0,10');
    const second = parseCentsOrNull('0,20');
    expect(first).toBe(10);
    expect(second).toBe(20);
    expect((first ?? 0) + (second ?? 0)).toBe(30);
    expect(parseCentsOrNull('0,29')).toBe(29);
    expect(parseCentsOrNull('19,99')).toBe(1999);
  });

  it('distingue campo vazio de valor inválido', () => {
    expect(parseBrlToCents('')).toEqual({ kind: 'empty' });
    expect(parseBrlToCents('   ')).toEqual({ kind: 'empty' });
    expect(parseBrlToCents('abc').kind).toBe('invalid');
  });

  it('recusa ponto como decimal e formatos ambíguos', () => {
    expect(parseBrlToCents('1.23').kind).toBe('invalid');
    expect(parseBrlToCents('1234.56').kind).toBe('invalid');
    expect(parseBrlToCents('12,34,56').kind).toBe('invalid');
    expect(parseBrlToCents(',50').kind).toBe('invalid');
    expect(parseBrlToCents('1234,567').kind).toBe('invalid');
    expect(parseBrlToCents('1 234,56').kind).toBe('invalid');
  });
});

describe('formatCentsAsBrlInput', () => {
  it('formata centavos como texto brasileiro', () => {
    expect(formatCentsAsBrlInput(123456)).toBe('1.234,56');
    expect(formatCentsAsBrlInput(123450)).toBe('1.234,50');
    expect(formatCentsAsBrlInput(9)).toBe('0,09');
    expect(formatCentsAsBrlInput(0)).toBe('0,00');
    expect(formatCentsAsBrlInput(-1000)).toBe('-10,00');
    expect(formatCentsAsBrlInput(100_000_000)).toBe('1.000.000,00');
  });

  it('faz round-trip com o parser', () => {
    for (const cents of [0, 1, 99, 100, 250, 123456, 100_000_000, -1000]) {
      expect(parseCentsOrNull(formatCentsAsBrlInput(cents))).toBe(cents);
    }
  });

  it('recusa centavos não inteiros', () => {
    expect(() => formatCentsAsBrlInput(1.5)).toThrow(RangeError);
  });
});
