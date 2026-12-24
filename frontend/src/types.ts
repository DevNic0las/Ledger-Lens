/** Tipos que espelham o contrato (docs/api-contract.md). Dinheiro sempre em centavos. */

export type AccountType = 'ASSET' | 'LIABILITY' | 'EQUITY' | 'REVENUE' | 'EXPENSE';

export type Account = {
  id: string;
  name: string;
  currency: string;
  type: string;
  /**
   * Saldo derivado, em centavos. O contrato (§6.1) garante o campo em `GET /accounts`;
   * `null` significa que a resposta veio sem ele (backend antigo) e a tela mostra "—".
   */
  balanceCents: number | null;
};

export type AccountPage = {
  items: Account[];
  page: number;
  size: number;
  total: number;
};

export type Direction = 'DEBIT' | 'CREDIT';

export type Entry = {
  id: string;
  accountId: string;
  direction: Direction;
  amountCents: number;
};

export type Transaction = {
  id: string;
  occurredAt: string;
  description: string;
  entries: Entry[];
};

export type TransactionPage = {
  items: Transaction[];
  nextCursor: string | null;
};

/** Lançamento no corpo de POST /transactions — sem id e sem occurredAt (gerados pelo servidor). */
export type TransactionRequestEntry = {
  accountId: string;
  direction: Direction;
  amountCents: number;
};

export type TransactionRequest = {
  /** Enviado byte a byte como digitado: a idempotência do backend compara sem trim. */
  description: string;
  entries: TransactionRequestEntry[];
};

/** Corpo de POST /imports (§6.7). `amount`/`balance` são decimais JSON; `balance` pode ser null. */
export type ImportLineType = 'INCOME' | 'EXPENSE';

export type ImportLine = {
  date: string;
  description: string;
  amount: number;
  type: ImportLineType;
  balance: number | null;
};

export type ImportWarning = {
  /** Índice base zero da linha citada. */
  index: number;
  message: string;
};

export type ImportResponse = {
  lines: ImportLine[];
  warnings: ImportWarning[];
};
