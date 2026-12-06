export type Account = {
  id: string;
  name: string;
  currency: string;
  type: string;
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
