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
import { Skeleton } from '@/components/ui/skeleton';
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table';
import { formatCents, formatInstant } from '@/lib/format';
import type { StatementState } from '@/state/useStatement';
import { STATEMENT_PAGE_SIZE } from '@/state/useStatement';

/**
 * Extrato paginado por cursor, já filtrado (ou não) pela conta selecionada em `AccountsPanel`.
 * A transação aparece uma vez com TODOS os lançamentos, inclusive os de outras contas (§6.4).
 */
export function StatementPanel({
  transactions,
  state,
  hasMore,
  accounts,
  selectedAccountId,
  onLoadMore,
  onRetry,
}: {
  transactions: Transaction[];
  state: StatementState;
  hasMore: boolean;
  accounts: Account[];
  selectedAccountId: string | null;
  onLoadMore: () => void;
  onRetry: () => void;
}) {
  const accountName = (id: string) => accounts.find((account) => account.id === id)?.name;
  const selectedName = accounts.find((account) => account.id === selectedAccountId)?.name;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Extrato</CardTitle>
        <CardDescription>
          {selectedName === undefined
            ? 'Transações mais recentes primeiro, paginadas por cursor.'
            : `Lançamentos de ${selectedName}, mais recentes primeiro.`}
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {state.kind === 'loading' && (
          <div className="flex flex-col gap-2">
            {[0, 1, 2].map((row) => (
              <Skeleton key={row} className="h-16 w-full" />
            ))}
          </div>
        )}

        {state.kind === 'error' && (
          <div role="alert" className="flex flex-col gap-2">
            <p className="text-sm text-destructive">{state.message}</p>
            <Button variant="outline" className="w-fit" onClick={onRetry}>
              Tentar de novo
            </Button>
          </div>
        )}

        {state.kind === 'ok' && transactions.length === 0 && (
          <p className="text-sm text-muted-foreground">
            {selectedAccountId === null
              ? 'Nenhuma transação no ledger ainda. Lance a primeira ao lado.'
              : 'Esta conta ainda não tem transações.'}
          </p>
        )}

        {transactions.length > 0 && (
          <div className="flex max-h-[28rem] flex-col gap-2 overflow-y-auto pr-1">
            {transactions.map((transaction) => (
              <article
                key={transaction.id}
                className="flex flex-col gap-1.5 rounded-lg border p-2.5"
                aria-label={`Transação ${transaction.description}`}
              >
                <div className="flex flex-wrap items-baseline justify-between gap-2">
                  <span className="text-sm font-medium break-words">
                    {transaction.description}
                  </span>
                  <span className="text-xs text-muted-foreground">
                    {formatInstant(transaction.occurredAt)}
                  </span>
                </div>
                <ul className="flex flex-col gap-1">
                  {transaction.entries.map((entry) => (
                    <li key={entry.id} className="flex flex-wrap items-center gap-2 text-xs">
                      <Badge variant={entry.direction === 'DEBIT' ? 'default' : 'secondary'}>
                        {entry.direction === 'DEBIT' ? 'D' : 'C'}
                      </Badge>
                      <span className="min-w-0 flex-1 truncate">
                        {accountName(entry.accountId) ?? (
                          <span className="font-mono">{entry.accountId}</span>
                        )}
                      </span>
                      <span className="font-mono tabular-nums">
                        {formatCents(entry.amountCents)}
                      </span>
                    </li>
                  ))}
                </ul>
              </article>
            ))}
          </div>
        )}

        {state.kind === 'loadingMore' && <Skeleton className="h-12 w-full" />}

        {state.kind === 'ok' && hasMore && (
          <Button variant="outline" className="w-fit" onClick={onLoadMore}>
            Carregar mais
          </Button>
        )}

        {state.kind === 'ok' && !hasMore && transactions.length > 0 && (
          <p className="text-xs text-muted-foreground">
            Fim do extrato ({transactions.length} transação(ões) carregada(s); página de{' '}
            {STATEMENT_PAGE_SIZE}).
          </p>
        )}
      </CardContent>
    </Card>
  );
}
