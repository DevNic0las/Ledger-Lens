import { useCallback, useEffect, useMemo, useState } from 'react';
import { fetchAccountPage, fetchTransactions } from '@/api';
import { ApiError } from '@/errors';
import type { Account, Transaction } from '@/types';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/components/ui/card';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';
import { formatCents, formatInstant } from '@/lib/format';

const PAGE_SIZE = 10;
const ACCOUNT_PAGE_SIZE = 200; // teto do backend: uma chamada traz o plano inteiro para o filtro

type LoadState =
  | { kind: 'loading' }
  | { kind: 'loadingMore' }
  | { kind: 'ok' }
  | { kind: 'error'; message: string };

export function TransactionsCard({ onRetryToken }: { onRetryToken: number }) {
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [cursor, setCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [state, setState] = useState<LoadState>({ kind: 'loading' });
  const [error, setError] = useState<string | null>(null);

  const [accounts, setAccounts] = useState<Account[]>([]);
  const [accountsError, setAccountsError] = useState(false);
  const [accountFilter, setAccountFilter] = useState<string>('all');

  const load = useCallback(async (accountId: string) => {
    setState({ kind: 'loading' });
    setError(null);
    setTransactions([]);
    setCursor(null);
    try {
      const page = await fetchTransactions({ limit: PAGE_SIZE, accountId: accountId === 'all' ? null : accountId });
      setTransactions(page.items);
      setCursor(page.nextCursor);
      setHasMore(page.nextCursor !== null);
      setState({ kind: 'ok' });
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Falha de rede ao carregar o extrato.';
      setState({ kind: 'error', message });
      setError(message);
    }
  }, []);

  const loadMore = useCallback(async (accountId: string, nextCursor: string) => {
    setState({ kind: 'loadingMore' });
    try {
      const page = await fetchTransactions({ limit: PAGE_SIZE, cursor: nextCursor, accountId: accountId === 'all' ? null : accountId });
      setTransactions((current) => {
        const seen = new Set(current.map((tx) => tx.id));
        const additions = page.items.filter((tx) => !seen.has(tx.id));
        return [...current, ...additions];
      });
      setCursor(page.nextCursor);
      setHasMore(page.nextCursor !== null);
      setState({ kind: 'ok' });
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Falha de rede ao carregar mais.';
      setState({ kind: 'error', message });
      setError(message);
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      setAccountsError(false);
      try {
        // Contas mudam raramente: OFFSET está adequado, e 200 é o teto aceito pelo backend.
        const page = await fetchAccountPage(0, ACCOUNT_PAGE_SIZE);
        if (!cancelled) {
          setAccounts(page.items);
        }
      } catch {
        if (!cancelled) {
          setAccountsError(true);
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [onRetryToken]);

  useEffect(() => {
    void load(accountFilter);
  }, [load, accountFilter, onRetryToken]);

  const accountName = useMemo(() => {
    const byId = new Map(accounts.map((account) => [account.id, account.name]));
    return (id: string) => byId.get(id);
  }, [accounts]);

  const selectedAccount = accountFilter === 'all' ? null : accountFilter;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Extrato</CardTitle>
        <CardDescription>
          Transações das mais recentes para as mais antigas. Paginação por cursor.
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center gap-2">
          <label htmlFor="account-filter" className="text-sm font-medium">
            Conta
          </label>
          <Select
            value={accountFilter}
            onValueChange={(value) => setAccountFilter(value)}
          >
            <SelectTrigger id="account-filter" className="w-56" aria-label="Filtrar por conta">
              <SelectValue placeholder="Todas as contas" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">Todas as contas</SelectItem>
              {accounts.map((account) => (
                <SelectItem key={account.id} value={account.id}>
                  {account.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          {accountsError && (
            <span className="text-sm text-destructive" role="alert">
              Contas indisponíveis para o filtro.
            </span>
          )}
        </div>

        {state.kind === 'loading' && (
          <div className="flex flex-col gap-2">
            {[0, 1, 2, 3].map((row) => (
              <Skeleton key={row} className="h-12 w-full" />
            ))}
          </div>
        )}

        {state.kind === 'error' && (
          <div role="alert" className="flex flex-col gap-2">
            <p className="text-sm text-destructive">{error}</p>
            <Button variant="outline" className="w-fit" onClick={() => void load(accountFilter)}>
              Tentar de novo
            </Button>
          </div>
        )}

        {state.kind === 'ok' && transactions.length === 0 && (
          <p className="text-sm text-muted-foreground">
            {selectedAccount === null
              ? 'Nenhuma transação no ledger.'
              : 'Esta conta não tem transações.'}
          </p>
        )}

        {transactions.length > 0 && (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Data</TableHead>
                <TableHead>Descrição</TableHead>
                <TableHead className="text-right">Lançamentos</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {transactions.map((transaction) => (
                <TableRow key={transaction.id}>
                  <TableCell className="whitespace-nowrap text-muted-foreground">
                    {formatInstant(transaction.occurredAt)}
                  </TableCell>
                  <TableCell className="font-medium">{transaction.description}</TableCell>
                  <TableCell>
                    <div className="flex flex-col items-end gap-1">
                      {transaction.entries.map((entry) => (
                        <div key={entry.id} className="flex items-center gap-2">
                          <span className="text-xs text-muted-foreground">
                            {accountName(entry.accountId) ?? 'conta removida'}
                          </span>
                          <Badge variant={entry.direction === 'DEBIT' ? 'default' : 'secondary'}>
                            {entry.direction === 'DEBIT' ? 'D' : 'C'} {formatCents(entry.amountCents)}
                          </Badge>
                        </div>
                      ))}
                    </div>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}

        {state.kind === 'loadingMore' && <Skeleton className="h-12 w-full" />}

        {state.kind === 'ok' && hasMore && (
          <Button
            variant="outline"
            className="w-fit"
            onClick={() => {
              if (cursor !== null) {
                void loadMore(accountFilter, cursor);
              }
            }}
          >
            Carregar mais
          </Button>
        )}

        {state.kind === 'ok' && !hasMore && transactions.length > 0 && (
          <p className="text-sm text-muted-foreground">Fim do extrato.</p>
        )}
      </CardContent>
    </Card>
  );
}
