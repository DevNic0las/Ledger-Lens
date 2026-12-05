import { useState } from 'react';
import { AccountsCard } from '@/screens/AccountsCard';
import { SuggestionCard } from '@/screens/SuggestionCard';
import { TransactionsCard } from '@/screens/TransactionsCard';
import { Button } from '@/components/ui/button';

type Tab = 'sugestao' | 'contas' | 'extrato';

const TABS: Array<{ id: Tab; label: string }> = [
  { id: 'sugestao', label: 'Sugestão' },
  { id: 'contas', label: 'Contas' },
  { id: 'extrato', label: 'Extrato' },
];

export default function App() {
  const [tab, setTab] = useState<Tab>('sugestao');
  const [retryToken, setRetryToken] = useState(0);

  const retryAll = () => setRetryToken((token) => token + 1);

  return (
    <main className="mx-auto max-w-3xl px-4 py-8">
      <div className="mb-6 flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-xl font-semibold">LedgerLens</h1>
        <Button variant="ghost" size="sm" onClick={retryAll}>
          Recarregar
        </Button>
      </div>

      <div role="tablist" aria-label="Seções" className="mb-4 flex gap-1">
        {TABS.map((entry) => (
          <button
            key={entry.id}
            role="tab"
            type="button"
            aria-selected={tab === entry.id}
            onClick={() => setTab(entry.id)}
            className={`rounded-lg px-3 py-1.5 text-sm font-medium transition-colors outline-none focus-visible:ring-3 focus-visible:ring-ring/50 ${
              tab === entry.id
                ? 'bg-primary text-primary-foreground'
                : 'text-muted-foreground hover:bg-muted hover:text-foreground'
            }`}
          >
            {entry.label}
          </button>
        ))}
      </div>

      {tab === 'sugestao' && <SuggestionCard onRetryToken={retryToken} />}
      {tab === 'contas' && <AccountsCard onRetryToken={retryToken} />}
      {tab === 'extrato' && <TransactionsCard onRetryToken={retryToken} />}
    </main>
  );
}
