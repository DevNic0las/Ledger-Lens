import { describe, expect, it } from 'vitest';
import type { FormEntry } from './transactionForm';
import {
  applyAccountToEntry,
  buildTransactionRequest,
  computeTotals,
  createEntry,
  entryWarning,
  initialEntries,
  suggestionDescription,
} from './transactionForm';

const ACCOUNT_1 = 'a5296991-c5f0-4f92-9b80-89949a038457';
const ACCOUNT_2 = 'd314211b-88af-4ffd-98d7-68349976cfc8';

let counter = 0;
const key = () => `key-${++counter}`;

function entry(overrides: Partial<FormEntry> = {}): FormEntry {
  return {
    key: key(),
    accountId: ACCOUNT_1,
    direction: 'DEBIT',
    amountText: '100,00',
    ...overrides,
  };
}

describe('createEntry / initialEntries', () => {
  it('a linha nasce sem conta e sem valor', () => {
    const created = createEntry('CREDIT', key);

    expect(created.accountId).toBe('');
    expect(created.amountText).toBe('');
    expect(created.direction).toBe('CREDIT');
    expect(created.key.length).toBeGreaterThan(0);
  });

  it('o formulário abre com um débito e um crédito, com chaves distintas', () => {
    const entries = initialEntries(key);

    expect(entries.map((item) => item.direction)).toEqual(['DEBIT', 'CREDIT']);
    expect(entries[0].key).not.toBe(entries[1].key);
  });
});

describe('computeTotals', () => {
  it('soma débitos e créditos e aponta balanceado', () => {
    const totals = computeTotals([
      entry({ direction: 'DEBIT', amountText: '100,00' }),
      entry({ direction: 'CREDIT', amountText: '60,00' }),
      entry({ direction: 'CREDIT', amountText: '40,00' }),
    ]);

    expect(totals).toEqual({
      debitCents: 10000,
      creditCents: 10000,
      differenceCents: 0,
      balanced: true,
    });
  });

  it('aponta desbalanceado com a diferença em centavos', () => {
    const totals = computeTotals([
      entry({ direction: 'DEBIT', amountText: '1.234,56' }),
      entry({ direction: 'CREDIT', amountText: '1.234,50' }),
    ]);

    expect(totals.balanced).toBe(false);
    expect(totals.differenceCents).toBe(6);
  });

  it('ignora linhas com valor inválido ou vazio', () => {
    const totals = computeTotals([
      entry({ direction: 'DEBIT', amountText: '10,00' }),
      entry({ direction: 'CREDIT', amountText: 'abc' }),
      entry({ direction: 'CREDIT', amountText: '' }),
    ]);

    expect(totals.debitCents).toBe(1000);
    expect(totals.creditCents).toBe(0);
    expect(totals.differenceCents).toBe(1000);
  });

  it('formulário vazio fecha em zero e é "balanceado"', () => {
    const totals = computeTotals([entry({ amountText: '' }), entry({ amountText: '' })]);

    expect(totals).toEqual({ debitCents: 0, creditCents: 0, differenceCents: 0, balanced: true });
  });

  it('soma centavos sem erro de ponto flutuante', () => {
    const totals = computeTotals([
      entry({ direction: 'DEBIT', amountText: '0,10' }),
      entry({ direction: 'DEBIT', amountText: '0,20' }),
      entry({ direction: 'CREDIT', amountText: '0,30' }),
    ]);

    expect(totals.debitCents).toBe(30);
    expect(totals.balanced).toBe(true);
  });
});

describe('buildTransactionRequest', () => {
  it('converte reais em centavos e monta o corpo do contrato', () => {
    const result = buildTransactionRequest('Pix para mercado', [
      entry({ direction: 'DEBIT', amountText: '1.234,56' }),
      entry({ direction: 'CREDIT', accountId: ACCOUNT_2, amountText: '1234,56' }),
    ]);

    expect(result.kind).toBe('ok');
    if (result.kind !== 'ok') {
      return;
    }
    expect(result.request).toEqual({
      description: 'Pix para mercado',
      entries: [
        { accountId: ACCOUNT_1, direction: 'DEBIT', amountCents: 123456 },
        { accountId: ACCOUNT_2, direction: 'CREDIT', amountCents: 123456 },
      ],
    });
  });

  it('envia a descrição SEM trim (identidade byte a byte da idempotência)', () => {
    const result = buildTransactionRequest('  Pix  ', [
      entry({ amountText: '10,00' }),
      entry({ amountText: '10,00' }),
    ]);

    expect(result.kind).toBe('ok');
    if (result.kind === 'ok') {
      expect(result.request.description).toBe('  Pix  ');
    }
  });

  it('permite enviar desbalanceado — é o caso que demonstra o 422 da API', () => {
    const result = buildTransactionRequest('Desbalanceada', [
      entry({ direction: 'DEBIT', amountText: '100,00' }),
      entry({ direction: 'CREDIT', amountText: '50,00' }),
    ]);

    expect(result.kind).toBe('ok');
    if (result.kind === 'ok') {
      expect(result.request.entries[0].amountCents).not.toBe(result.request.entries[1].amountCents);
    }
  });

  it('permite enviar valor zero/negativo — demonstra AMOUNT_NOT_POSITIVE', () => {
    const result = buildTransactionRequest('Zero', [
      entry({ amountText: '0,00' }),
      entry({ amountText: '0,00' }),
    ]);

    expect(result.kind).toBe('ok');
    if (result.kind === 'ok') {
      expect(result.request.entries.every((item) => item.amountCents === 0)).toBe(true);
    }
  });

  it('permite enviar uma única linha — demonstra TOO_FEW_ENTRIES', () => {
    const result = buildTransactionRequest('Uma linha só', [entry({ amountText: '10,00' })]);

    expect(result.kind).toBe('ok');
    if (result.kind === 'ok') {
      expect(result.request.entries).toHaveLength(1);
    }
  });

  it('bloqueia descrição em branco com erro de descrição', () => {
    const result = buildTransactionRequest('   ', [
      entry({ amountText: '10,00' }),
      entry({ amountText: '10,00' }),
    ]);

    expect(result.kind).toBe('invalid');
    if (result.kind === 'invalid') {
      expect(result.descriptionError).toBe('Descreva a transação.');
    }
  });

  it('bloqueia linha sem conta escolhida', () => {
    const result = buildTransactionRequest('Sem conta', [
      entry({ accountId: '', amountText: '10,00' }),
      entry({ amountText: '10,00' }),
    ]);

    expect(result.kind).toBe('invalid');
    if (result.kind === 'invalid') {
      expect(result.entryIssues[0]).toEqual({
        entryKey: expect.any(String),
        field: 'account',
        message: expect.stringContaining('escolha a conta'),
      });
    }
  });

  it('atribui o erro ao campo certo (conta vs. valor)', () => {
    const missingAccount = buildTransactionRequest('x', [
      entry({ accountId: '', amountText: '10,00' }),
      entry({ amountText: '10,00' }),
    ]);
    expect(missingAccount.kind).toBe('invalid');
    if (missingAccount.kind === 'invalid') {
      expect(missingAccount.entryIssues.every((issue) => issue.field === 'account')).toBe(true);
    }

    const badAmount = buildTransactionRequest('x', [
      entry({ amountText: 'abc' }),
      entry({ amountText: '10,00' }),
    ]);
    expect(badAmount.kind).toBe('invalid');
    if (badAmount.kind === 'invalid') {
      expect(badAmount.entryIssues[0].field).toBe('amount');
    }
  });

  it('bloqueia valor vazio e valor não numérico com a linha certa', () => {
    const emptyAmount = buildTransactionRequest('Vazio', [
      entry({ amountText: '' }),
      entry({ amountText: '10,00' }),
    ]);
    expect(emptyAmount.kind).toBe('invalid');

    const invalidAmount = buildTransactionRequest('Inválido', [
      entry({ amountText: 'abc' }),
      entry({ amountText: '10,00' }),
    ]);
    expect(invalidAmount.kind).toBe('invalid');
    if (invalidAmount.kind === 'invalid') {
      expect(invalidAmount.entryIssues[0].message).toContain('Use o formato 1.234,56');
    }
  });

  it('bloqueia lista sem nenhuma linha', () => {
    const result = buildTransactionRequest('Sem linhas', []);

    expect(result.kind).toBe('invalid');
    if (result.kind === 'invalid') {
      expect(result.entryIssues.at(-1)?.message).toBe('Adicione ao menos um lançamento.');
    }
  });
});

describe('entryWarning', () => {
  it('avisa valor não positivo sem bloquear', () => {
    expect(entryWarning(entry({ amountText: '0,00' }))).toContain('422');
    expect(entryWarning(entry({ amountText: '-5,00' }))).toContain('422');
  });

  it('não avisa valor positivo ou ainda inválido', () => {
    expect(entryWarning(entry({ amountText: '1,00' }))).toBeNull();
    expect(entryWarning(entry({ amountText: '' }))).toBeNull();
  });
});

describe('applyAccountToEntry / suggestionDescription', () => {
  it('aplica a conta sugerida preservando direção e valor', () => {
    const original = entry({ accountId: '', direction: 'CREDIT', amountText: '42,00' });
    const applied = applyAccountToEntry(original, ACCOUNT_2);

    expect(applied.accountId).toBe(ACCOUNT_2);
    expect(applied.direction).toBe('CREDIT');
    expect(applied.amountText).toBe('42,00');
    expect(applied.key).toBe(original.key);
  });

  it('a descrição do sugeridor vai sem espaços das pontas e limitada a 200', () => {
    expect(suggestionDescription('  padaria  ')).toBe('padaria');
    expect(suggestionDescription('a'.repeat(250))).toHaveLength(200);
  });
});
