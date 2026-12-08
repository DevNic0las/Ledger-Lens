import type { Account } from '@/types';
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
import { formatAccountType, formatCents } from '@/lib/format';
import type { AccountsState } from '@/state/useAccounts';
import { ACCOUNT_PAGE_SIZE } from '@/state/useAccounts';

/**
 * Contas com saldo derivado. Clicar numa conta filtra o extrato ao lado; clicar de novo
 * (ou em "Todas") volta a mostrar o ledger inteiro. O saldo vem de `GET /accounts`
 * (§6.1) — `GET /accounts/{id}` NÃO tem saldo e não é usado aqui.
 */
export function AccountsPanel({
  state,
  selectedAccountId,
  onSelect,
  onRetry,
}: {
  state: AccountsState;
  selectedAccountId: string | null;
  onSelect: (accountId: string | null) => void;
  onRetry: () => void;
}) {
  const page = state.kind === 'ok' ? state.page : null;
  const missingBalance = page?.items.some((account) => account.balanceCents === null) ?? false;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Contas</CardTitle>
        <CardDescription>
          {page === null
            ? 'Plano de contas com saldo derivado dos lançamentos.'
            : `${page.total} conta(s). Clique para filtrar o extrato.`}
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {state.kind === 'loading' && (
          <div className="flex flex-col gap-2">
            {[0, 1, 2, 3].map((row) => (
              <Skeleton key={row} className="h-9 w-full" />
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

        {page !== null && page.items.length === 0 && (
          <p className="text-sm text-muted-foreground">
            Nenhuma conta cadastrada. Sem conta não há como lançar — cadastre pelo endpoint
            POST /accounts (fora desta tela).
          </p>
        )}

        {page !== null && page.items.length > 0 && (
          <>
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs text-muted-foreground">
                {selectedAccountId === null
                  ? 'Extrato: todas as contas'
                  : 'Extrato filtrado pela conta escolhida'}
              </span>
              {selectedAccountId !== null && (
                <Button variant="ghost" size="sm" onClick={() => onSelect(null)}>
                  Ver todas
                </Button>
              )}
            </div>

            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Nome</TableHead>
                  <TableHead>Tipo</TableHead>
                  <TableHead className="text-right">Saldo</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {page.items.map((account: Account) => {
                  const selected = account.id === selectedAccountId;
                  return (
                    <TableRow
                      key={account.id}
                      aria-selected={selected}
                      className={selected ? 'bg-muted/60' : undefined}
                    >
                      <TableCell className="font-medium">
                        <button
                          type="button"
                          className="text-left underline-offset-3 hover:underline focus-visible:underline"
                          aria-pressed={selected}
                          onClick={() => onSelect(selected ? null : account.id)}
                          title="Filtrar o extrato por esta conta"
                        >
                          {account.name}
                        </button>
                      </TableCell>
                      <TableCell>
                        <Badge variant="secondary">{formatAccountType(account.type)}</Badge>
                      </TableCell>
                      <TableCell className="text-right font-mono tabular-nums">
                        {account.balanceCents === null ? '—' : formatCents(account.balanceCents)}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>

            {page.total > ACCOUNT_PAGE_SIZE && (
              <p className="text-xs text-muted-foreground">
                Mostrando as primeiras {ACCOUNT_PAGE_SIZE} de {page.total} contas.
              </p>
            )}

            {missingBalance && (
              <p className="text-xs text-muted-foreground">
                O backend não devolveu <code>balanceCents</code>; saldos aparecem como “—”.
              </p>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}
