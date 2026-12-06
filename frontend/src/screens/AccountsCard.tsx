import { useCallback, useEffect, useState } from 'react';
import { fetchAccountPage } from '@/api';
import { ApiError } from '@/errors';
import type { AccountPage } from '@/types';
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
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';

const PAGE_SIZE = 10;

type LoadState =
  | { kind: 'loading' }
  | { kind: 'ok'; page: AccountPage }
  | { kind: 'error'; message: string };

const TYPE_LABEL: Record<string, string> = {
  ASSET: 'ativo',
  LIABILITY: 'passivo',
  EQUITY: 'patrimônio',
  REVENUE: 'receita',
  EXPENSE: 'despesa',
};

export function AccountsCard({ onRetryToken }: { onRetryToken: number }) {
  const [state, setState] = useState<LoadState>({ kind: 'loading' });
  const [pageIndex, setPageIndex] = useState(0);

  const load = useCallback(async (page: number) => {
    setState({ kind: 'loading' });
    try {
      const result = await fetchAccountPage(page, PAGE_SIZE);
      setState({ kind: 'ok', page: result });
    } catch (error) {
      setState({
        kind: 'error',
        message: error instanceof ApiError ? error.message : 'Falha de rede ao listar contas.',
      });
    }
  }, []);

  useEffect(() => {
    void load(pageIndex);
  }, [load, pageIndex, onRetryToken]);

  const result = state.kind === 'ok' ? state.page : null;
  const lastPage = result === null ? 0 : Math.max(0, Math.ceil(result.total / PAGE_SIZE) - 1);

  return (
    <Card>
      <CardHeader>
        <CardTitle>Contas</CardTitle>
        <CardDescription>
          {result === null
            ? 'Plano de contas do ledger.'
            : `${result.total} conta(s) no plano de contas.`}
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {state.kind === 'loading' && (
          <div className="flex flex-col gap-2">
            {[0, 1, 2].map((row) => (
              <Skeleton key={row} className="h-9 w-full" />
            ))}
          </div>
        )}

        {state.kind === 'error' && (
          <div role="alert" className="flex flex-col gap-2">
            <p className="text-sm text-destructive">{state.message}</p>
            <Button
              variant="outline"
              className="w-fit"
              onClick={() => void load(pageIndex)}
            >
              Tentar de novo
            </Button>
          </div>
        )}

        {result !== null && result.items.length === 0 && (
          <p className="text-sm text-muted-foreground">
            Nenhuma conta cadastrada. Crie contas pelo endpoint POST /accounts.
          </p>
        )}

        {result !== null && result.items.length > 0 && (
          <>
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Nome</TableHead>
                  <TableHead>Moeda</TableHead>
                  <TableHead>Tipo</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {result.items.map((account) => (
                  <TableRow key={account.id}>
                    <TableCell className="font-medium">{account.name}</TableCell>
                    <TableCell>{account.currency}</TableCell>
                    <TableCell>
                      <Badge variant="secondary">
                        {TYPE_LABEL[account.type] ?? account.type}
                      </Badge>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>

            <div className="flex items-center justify-between gap-2">
              <span className="text-sm text-muted-foreground">
                Página {result.page + 1} de {lastPage + 1}
              </span>
              <div className="flex gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={result.page === 0}
                  onClick={() => setPageIndex(result.page - 1)}
                >
                  Anterior
                </Button>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={result.page >= lastPage}
                  onClick={() => setPageIndex(result.page + 1)}
                >
                  Próxima
                </Button>
              </div>
            </div>
          </>
        )}
      </CardContent>
    </Card>
  );
}
