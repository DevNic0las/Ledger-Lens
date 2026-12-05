import { useCallback, useEffect, useState } from 'react';
import { fetchAccountPage, suggestAccount, type Account } from '@/api';
import { decideScreenState, type ScreenState } from '@/state/screenState';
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
import { Skeleton } from '@/components/ui/skeleton';
import { formatConfidence } from '@/lib/format';

/**
 * Tela de sugestão de conta. A sugestão é proposta, nunca categorização automática:
 * em qualquer estado com resultado o usuário troca a conta pelo select. "Confirmar" é
 * provisório — o backend só grava transação via POST /transactions, que exige lançamentos
 * balanceados que esta tela não coleta; nada é gravado.
 */

type Phase = 'idle' | 'loading' | 'result';

const MAX_DESCRIPTION_LENGTH = 200; // mesmo limite validado pelo backend (400 acima disso)

export function SuggestionCard({ onRetryToken }: { onRetryToken: number }) {
  const [description, setDescription] = useState('');
  const [phase, setPhase] = useState<Phase>('idle');
  const [result, setResult] = useState<ScreenState | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [confirmed, setConfirmed] = useState<{ accountId: string; name: string } | null>(null);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [accountsError, setAccountsError] = useState(false);

  const loadAccounts = useCallback(async () => {
    setAccountsError(false);
    try {
      // O select precisa do plano inteiro: 200 é o teto aceito pelo backend.
      const page = await fetchAccountPage(0, 200);
      setAccounts(page.items);
    } catch {
      setAccountsError(true);
    }
  }, []);

  useEffect(() => {
    void loadAccounts();
  }, [loadAccounts, onRetryToken]);

  const canSuggest = description.trim().length > 0 && phase !== 'loading';

  async function requestSuggestion() {
    if (!canSuggest) {
      return;
    }
    setPhase('loading');
    setConfirmed(null);
    const outcome = await suggestAccount(description.trim());
    const state = decideScreenState(
      outcome.kind === 'ok'
        ? { kind: 'ok', body: outcome.accountId === null ? { confidence: outcome.confidence } : { accountId: outcome.accountId, confidence: outcome.confidence } }
        : outcome.kind === 'network'
          ? { kind: 'network' }
          : { kind: 'http', status: outcome.status },
    );
    setResult(state);
    setSelectedId(state.kind === 'suggestion' ? state.accountId : null);
    setPhase('result');
  }

  const sortedAccounts = [...accounts].sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));
  const chosen = accounts.find((account) => account.id === selectedId);
  const suggested =
    result !== null && result.kind === 'suggestion'
      ? accounts.find((account) => account.id === result.accountId)
      : undefined;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Sugestão de conta</CardTitle>
        <CardDescription>
          Descreva o lançamento e receba uma proposta de conta. A proposta é um palpite do
          sugeridor: você decide.
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {accountsError && (
          <div role="alert" className="flex flex-col gap-2">
            <p className="text-sm text-destructive">Não foi possível carregar a lista de contas.</p>
            <Button variant="outline" className="w-fit" onClick={() => void loadAccounts()}>
              Tentar de novo
            </Button>
          </div>
        )}

        <form
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            void requestSuggestion();
          }}
        >
          <div className="flex flex-col gap-1.5">
            <label htmlFor="description" className="text-sm font-medium">
              Descrição do lançamento
            </label>
            <input
              id="description"
              type="text"
              value={description}
              maxLength={MAX_DESCRIPTION_LENGTH}
              onChange={(event) => setDescription(event.target.value)}
              placeholder="Ex.: padaria da esquina, 12 de maio"
              autoComplete="off"
              disabled={phase === 'loading'}
              className="h-9 w-full rounded-lg border border-input bg-transparent px-3 text-sm transition-colors outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 disabled:cursor-not-allowed disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 dark:bg-input/30"
            />
          </div>
          <Button type="submit" disabled={!canSuggest} className="w-fit">
            {phase === 'loading' ? 'Consultando…' : 'Sugerir'}
          </Button>
        </form>

        <section aria-live="polite" aria-busy={phase === 'loading'} className="flex flex-col gap-3">
          {phase === 'idle' && (
            <p className="text-sm text-muted-foreground">O resultado da sugestão aparece aqui.</p>
          )}

          {phase === 'loading' && (
            <div className="flex flex-col gap-2">
              <Skeleton className="h-16 w-full" />
              <p className="text-sm text-muted-foreground">Consultando o sugeridor…</p>
            </div>
          )}

          {phase === 'result' && result !== null && (
            <>
              {result.kind === 'suggestion' && (
                <div className="rounded-lg border px-3 py-2" role="status">
                  <p className="text-sm font-medium">Sugestão</p>
                  <p className="text-lg">
                    {suggested !== undefined ? suggested.name : `Conta não listada (${result.accountId})`}
                  </p>
                  <p className="text-sm text-muted-foreground">
                    Confiança: {formatConfidence(result.confidence)}
                  </p>
                </div>
              )}

              {result.kind === 'noSuggestion' && (
                <div className="rounded-lg border px-3 py-2" role="status">
                  <p className="text-sm font-medium">Sem sugestão</p>
                  <p className="text-sm text-muted-foreground">
                    O sugeridor não reconheceu esta descrição
                    {result.confidence !== null && (
                      <> — confiança de {formatConfidence(result.confidence)}, abaixo do limite de 50%</>
                    )}
                    . Escolha a conta manualmente.
                  </p>
                </div>
              )}

              {result.kind === 'error' && (
                <div role="alert" className="flex flex-col gap-2">
                  <p className="text-sm text-destructive">
                    {result.status === null
                      ? 'Não foi possível falar com o backend (falha de rede ou backend fora do ar).'
                      : `O backend respondeu ${result.status}. Verifique se ele está de pé e tente de novo.`}
                  </p>
                  <Button variant="outline" className="w-fit" onClick={() => void requestSuggestion()}>
                    Tentar de novo
                  </Button>
                </div>
              )}

              {result.kind !== 'error' && (
                <>
                  <div className="flex flex-col gap-1.5">
                    <label htmlFor="account-select" className="text-sm font-medium">
                      Conta escolhida
                    </label>
                    <Select
                      value={selectedId ?? ''}
                      onValueChange={(value) => {
                        setSelectedId(value === '' ? null : value);
                        setConfirmed(null);
                      }}
                    >
                      <SelectTrigger id="account-select" className="w-full" aria-label="Conta escolhida">
                        <SelectValue
                          placeholder={accounts.length === 0 ? 'Carregando contas…' : 'Escolha uma conta…'}
                        />
                      </SelectTrigger>
                      <SelectContent>
                        {sortedAccounts.map((account) => (
                          <SelectItem key={account.id} value={account.id}>
                            {account.name} ({account.currency}, {account.type.toLowerCase()})
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  </div>

                  <div className="flex items-center gap-3">
                    <Button
                      disabled={selectedId === null}
                      className="w-fit"
                      onClick={() => {
                        if (selectedId !== null && chosen !== undefined) {
                          setConfirmed({ accountId: selectedId, name: chosen.name });
                        }
                      }}
                    >
                      Confirmar
                    </Button>
                    <span className="text-sm text-muted-foreground">Demonstração: nada é gravado.</span>
                  </div>

                  {confirmed !== null && (
                    <div className="rounded-lg border px-3 py-2" role="status">
                      <p className="text-sm">
                        Escolha registrada nesta tela: <strong>{confirmed.name}</strong>
                        <Badge variant="secondary" className="ml-2">
                          local
                        </Badge>
                        {result.kind === 'suggestion' && confirmed.accountId !== result.accountId
                          ? ' (trocou a sugestão)'
                          : ''}
                      </p>
                    </div>
                  )}
                </>
              )}
            </>
          )}
        </section>
      </CardContent>
    </Card>
  );
}
