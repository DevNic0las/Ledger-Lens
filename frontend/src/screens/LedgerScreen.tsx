import { useState } from 'react';
import { AccountsPanel } from '@/screens/AccountsPanel';
import { ImportScreen } from '@/screens/ImportScreen';
import { StatementPanel } from '@/screens/StatementPanel';
import { TransactionForm } from '@/screens/TransactionForm';
import { SiteLink } from '@/components/SiteLink';
import { Button, buttonVariants } from '@/components/ui/button';
import { cn } from '@/lib/utils';
import { useAccounts } from '@/state/useAccounts';
import { useStatement } from '@/state/useStatement';

type ScreenTab = 'lançar' | 'importar';

/**
 * Tela autenticada. Os hooks de dados vivem AQUI, não em `App`: assim nenhuma chamada
 * acontece antes do login (sem credencial, todo fetch era um 401) e, ao entrar, os
 * dados carregam com a credencial já registrada.
 *
 * O `refreshToken` sobe a cada lançamento bem-sucedido e recarrega contas e extrato:
 * saldo derivado e extrato refletem o que a API acabou de gravar.
 */
export function LedgerScreen({ onSignOut }: { onSignOut: () => void }) {
  const [refreshToken, setRefreshToken] = useState(0);
  const [selectedAccountId, setSelectedAccountId] = useState<string | null>(null);
  const [tab, setTab] = useState<ScreenTab>('lançar');

  const { state: accountsState, accounts, reload: reloadAccounts } = useAccounts(refreshToken);
  const statement = useStatement(selectedAccountId, refreshToken);

  const reloadAll = () => {
    reloadAccounts();
    statement.reload();
  };

  return (
    <main
      id="main-content"
      tabIndex={-1}
      className="mx-auto flex max-w-6xl flex-col gap-6 px-4 py-8 outline-none"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold">LedgerLens</h1>
          <p className="text-sm text-muted-foreground">
            Lançamento de dupla entrada com idempotência, sugestão de conta e extrato.
          </p>
        </div>
        <div className="flex gap-2">
          <SiteLink
            href="/"
            className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }))}
          >
            Início
          </SiteLink>
          <Button variant="ghost" size="sm" onClick={reloadAll}>
            Recarregar
          </Button>
          <Button variant="outline" size="sm" onClick={onSignOut}>
            Sair
          </Button>
        </div>
      </div>

      <div role="tablist" aria-label="Seções" className="flex w-fit gap-1 rounded-lg border p-1">
        <Button
          role="tab"
          aria-selected={tab === 'lançar'}
          variant={tab === 'lançar' ? 'secondary' : 'ghost'}
          size="sm"
          onClick={() => setTab('lançar')}
        >
          Lançar
        </Button>
        <Button
          role="tab"
          aria-selected={tab === 'importar'}
          variant={tab === 'importar' ? 'secondary' : 'ghost'}
          size="sm"
          onClick={() => setTab('importar')}
        >
          Importar extrato
        </Button>
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        <div className="flex min-w-0 flex-col gap-6">
          {tab === 'lançar' ? (
            <TransactionForm
              accounts={accounts}
              onCommitted={() => setRefreshToken((token) => token + 1)}
            />
          ) : (
            <ImportScreen />
          )}
        </div>

        <div className="flex min-w-0 flex-col gap-6">
          <AccountsPanel
            state={accountsState}
            selectedAccountId={selectedAccountId}
            onSelect={setSelectedAccountId}
            onRetry={reloadAccounts}
          />
          <StatementPanel
            transactions={statement.transactions}
            state={statement.state}
            hasMore={statement.hasMore}
            accounts={accounts}
            selectedAccountId={selectedAccountId}
            onLoadMore={statement.loadMore}
            onRetry={statement.reload}
          />
        </div>
      </div>
    </main>
  );
}
