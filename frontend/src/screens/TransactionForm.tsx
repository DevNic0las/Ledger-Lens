import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { postTransaction } from '@/api';
import { ApiError } from '@/errors';
import type { Account, Direction } from '@/types';
import {
  beginAttempt,
  createSessionPendingAttemptStore,
  newIdempotencyState,
  restoreIdempotencyState,
  settleAttempt,
  transactionContentHash,
  type IdempotencyState,
  type PendingAttemptStore,
} from '@/state/idempotency';
import {
  errorFeedback,
  httpBadgeLabel,
  isSuccessFeedback,
  successFeedback,
  type PostFeedback,
} from '@/state/postFeedback';
import { canApplySuggestion, type SuggestionView } from '@/state/suggestion';
import { useAccountSuggestion, SUGGEST_DEBOUNCE_MS } from '@/state/useAccountSuggestion';
import {
  applyAccountToEntry,
  buildTransactionRequest,
  canApplyAccountToLine,
  computeTotals,
  createEntry,
  entryWarning,
  initialEntries,
  MAX_DESCRIPTION_LENGTH,
  MAX_ENTRIES,
  suggestionDescription,
  type FormEntry,
} from '@/state/transactionForm';
import { formatAccountType, formatCents, formatConfidence, formatSignedCents } from '@/lib/format';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { TransactionSummary } from '@/screens/TransactionSummary';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';

const DIRECTION_ITEMS: Array<{ value: Direction; label: string }> = [
  { value: 'DEBIT', label: 'Débito' },
  { value: 'CREDIT', label: 'Crédito' },
];

/** Só para o painel de sugestão: quantos segundos o debounce espera. */
const DEBOUNCE_LABEL = `${SUGGEST_DEBOUNCE_MS} ms`;

/**
 * Um único store por aba: a tentativa pendente é da aba, não do componente. A chave só é
 * gravada quando um envio acontece (`beginAttempt`) e apagada quando a resposta é
 * definitiva (`settleAttempt`, 201/200/409).
 */
const PENDING_STORE: PendingAttemptStore = createSessionPendingAttemptStore();

type LineError = { account?: string; amount?: string };

export function TransactionForm({
  accounts,
  onCommitted,
}: {
  accounts: Account[];
  onCommitted: () => void;
}) {
  const [description, setDescription] = useState('');
  const [entries, setEntries] = useState<FormEntry[]>(() => initialEntries());
  /**
   * Ao abrir o formulário, uma tentativa pendente na aba é adotada: se o conteúdo for o
   * mesmo, o retry reusa a chave que o backend (talvez) já gravou; se for outro, o hash
   * não bate e a chave é renovada no envio.
   */
  const [idempotency, setIdempotency] = useState<IdempotencyState>(() =>
    restoreIdempotencyState(PENDING_STORE),
  );
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<PostFeedback | null>(null);
  const [descriptionError, setDescriptionError] = useState<string | null>(null);
  const [lineErrors, setLineErrors] = useState<Record<string, LineError>>({});
  const [applyTargetKey, setApplyTargetKey] = useState<string>('');
  const [cooldownUntil, setCooldownUntil] = useState<number | null>(null);
  const [clock, setClock] = useState(() => Date.now());

  const suggestion = useAccountSuggestion(description);
  const totals = useMemo(() => computeTotals(entries), [entries]);

  const accountItems = useMemo(
    () =>
      accounts.map((account) => ({
        value: account.id,
        label: `${account.name} · ${formatAccountType(account.type)}`,
      })),
    [accounts],
  );
  const accountName = useMemo(() => {
    const byId = new Map(accounts.map((account) => [account.id, account.name]));
    return (id: string) => byId.get(id);
  }, [accounts]);

  const suggestedAccount =
    suggestion.kind === 'suggested'
      ? accounts.find((account) => account.id === suggestion.accountId)
      : undefined;

  // Alvo do botão "Aplicar": a linha escolhida, se ainda existir; senão a primeira sem conta.
  const applyTarget =
    entries.find((entry) => entry.key === applyTargetKey) ??
    entries.find((entry) => entry.accountId === '') ??
    entries[0];

  useEffect(() => {
    if (cooldownUntil === null) {
      return;
    }
    const timer = setInterval(() => {
      if (Date.now() >= cooldownUntil) {
        setCooldownUntil(null);
      } else {
        setClock(Date.now());
      }
    }, 500);
    return () => clearInterval(timer);
  }, [cooldownUntil]);

  const secondsLeft =
    cooldownUntil === null ? 0 : Math.max(0, Math.ceil((cooldownUntil - clock) / 1000));

  function updateEntry(key: string, patch: Partial<FormEntry>) {
    setEntries((current) =>
      current.map((entry) => (entry.key === key ? { ...entry, ...patch } : entry)),
    );
    setLineErrors((current) => {
      if (current[key] === undefined) {
        return current;
      }
      const next = { ...current };
      delete next[key];
      return next;
    });
  }

  function removeEntry(key: string) {
    setEntries((current) => current.filter((entry) => entry.key !== key));
  }

  function addEntry(direction: Direction) {
    if (entries.length >= MAX_ENTRIES) {
      return;
    }
    setEntries((current) => [...current, createEntry(direction)]);
  }

  /** Limpa o formulário e gera chave nova — a próxima transação não é a mesma tentativa. */
  function resetForm() {
    setDescription('');
    setEntries(initialEntries());
    setLineErrors({});
    setDescriptionError(null);
    setFeedback(null);
    setApplyTargetKey('');
    // Limpar é decisão explícita do usuário: a tentativa pendente deixa de valer.
    PENDING_STORE.clear();
    setIdempotency(newIdempotencyState());
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (submitting || secondsLeft > 0) {
      return;
    }

    const built = buildTransactionRequest(description, entries);
    if (built.kind === 'invalid') {
      setDescriptionError(built.descriptionError);
      const byLine: Record<string, LineError> = {};
      for (const issue of built.entryIssues) {
        byLine[issue.entryKey] = { [issue.field]: issue.message };
      }
      setLineErrors(byLine);
      return;
    }

    setDescriptionError(null);
    setLineErrors({});

    // Mesma chave enquanto o conteúdo for o mesmo da última tentativa; troca se mudou.
    // `beginAttempt` grava (chave, hash) no sessionStorage antes do envio: se a resposta
    // se perder, recarregar a aba ainda permite o retry com a mesma chave.
    const attempt = beginAttempt(idempotency, built.request, PENDING_STORE);
    setIdempotency(attempt);

    setSubmitting(true);
    setFeedback(null);
    try {
      const result = await postTransaction(built.request, attempt.key);
      setFeedback(successFeedback(result.status, result.transaction, result.replayed));
      // 201/200 encerram a tentativa lógica: a próxima transação usa chave nova.
      setIdempotency(settleAttempt(attempt, result.status, PENDING_STORE));
      setDescription('');
      setEntries(initialEntries());
      setApplyTargetKey('');
      onCommitted();
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      const status = apiError?.status ?? null;
      const mapped = errorFeedback(status, apiError?.problem ?? null);
      setFeedback(mapped);
      // 409 prende a chave ao conteúdo antigo: renovar permite reenviar o mesmo pedido.
      // Em rede/timeout/5xx/422 a tentativa fica pendente e a mesma chave é reenviada.
      setIdempotency(settleAttempt(attempt, status, PENDING_STORE));
      if (mapped.kind === 'rateLimited' && mapped.retryAfterSeconds !== null) {
        setCooldownUntil(Date.now() + mapped.retryAfterSeconds * 1000);
        setClock(Date.now());
      }
    } finally {
      setSubmitting(false);
    }
  }

  const currentHash = (() => {
    const built = buildTransactionRequest(description, entries);
    return built.kind === 'ok' ? transactionContentHash(built.request) : null;
  })();
  const keyWillBeReused = currentHash !== null && idempotency.attemptedHash === currentHash;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Lançar transação</CardTitle>
        <CardDescription>
          Dupla entrada: débitos e créditos fecham em zero. A conta sugerida é uma proposta —
          você sempre pode trocar pelo select.
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form className="flex flex-col gap-4" onSubmit={handleSubmit} noValidate>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="transaction-description">Descrição</Label>
            <Input
              id="transaction-description"
              value={description}
              maxLength={MAX_DESCRIPTION_LENGTH}
              autoComplete="off"
              placeholder="Ex.: Pix para o mercado"
              aria-invalid={descriptionError !== null}
              aria-describedby={descriptionError !== null ? 'description-error' : undefined}
              onChange={(event) => {
                setDescription(event.target.value);
                setDescriptionError(null);
              }}
            />
            {descriptionError !== null && (
              <p id="description-error" role="alert" className="text-sm text-destructive">
                {descriptionError}
              </p>
            )}
          </div>

          <SuggestionPanel
            suggestion={suggestion}
            suggestedAccountName={suggestedAccount?.name}
            entries={entries}
            applyTarget={applyTarget}
            onApplyTargetChange={setApplyTargetKey}
            onApply={(accountId) => {
              if (applyTarget !== undefined) {
                setEntries((current) =>
                  current.map((entry) =>
                    entry.key === applyTarget.key ? applyAccountToEntry(entry, accountId) : entry,
                  ),
                );
              }
            }}
          />

          <section className="flex flex-col gap-2" aria-label="Lançamentos">
            <div className="flex items-center justify-between gap-2">
              <h3 className="text-sm font-medium">Lançamentos</h3>
              <span className="text-xs text-muted-foreground">
                {entries.length}/{MAX_ENTRIES} linhas
              </span>
            </div>

            {entries.map((entry, index) => {
              const error = lineErrors[entry.key];
              const warning = entryWarning(entry);
              return (
                <div
                  key={entry.key}
                  className="flex flex-col gap-2 rounded-lg border p-2.5"
                  aria-label={`Lançamento ${index + 1}`}
                >
                  <div className="flex flex-wrap items-end gap-2">
                    <div className="flex min-w-0 flex-1 flex-col gap-1">
                      <Label htmlFor={`account-${entry.key}`} className="text-xs">
                        Conta
                      </Label>
                      <Select
                        items={accountItems}
                        value={entry.accountId === '' ? null : entry.accountId}
                        onValueChange={(value) => {
                          if (typeof value === 'string') {
                            updateEntry(entry.key, { accountId: value });
                          }
                        }}
                      >
                        <SelectTrigger
                          id={`account-${entry.key}`}
                          className="w-full"
                          aria-label={`Conta da linha ${index + 1}`}
                          aria-invalid={error?.account !== undefined}
                        >
                          <SelectValue
                            placeholder={
                              accounts.length === 0 ? 'Nenhuma conta disponível' : 'Escolha a conta'
                            }
                          />
                        </SelectTrigger>
                        <SelectContent>
                          {accountItems.map((item) => (
                            <SelectItem key={item.value} value={item.value}>
                              {item.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    </div>

                    <div className="flex w-28 flex-col gap-1">
                      <Label htmlFor={`direction-${entry.key}`} className="text-xs">
                        Direção
                      </Label>
                      <Select
                        items={DIRECTION_ITEMS}
                        value={entry.direction}
                        onValueChange={(value) => {
                          if (value === 'DEBIT' || value === 'CREDIT') {
                            updateEntry(entry.key, { direction: value });
                          }
                        }}
                      >
                        <SelectTrigger
                          id={`direction-${entry.key}`}
                          className="w-full"
                          aria-label={`Direção da linha ${index + 1}`}
                        >
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {DIRECTION_ITEMS.map((item) => (
                            <SelectItem key={item.value} value={item.value}>
                              {item.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    </div>

                    <div className="flex w-36 flex-col gap-1">
                      <Label htmlFor={`amount-${entry.key}`} className="text-xs">
                        Valor (R$)
                      </Label>
                      <Input
                        id={`amount-${entry.key}`}
                        value={entry.amountText}
                        inputMode="decimal"
                        autoComplete="off"
                        placeholder="0,00"
                        className="text-right font-mono tabular-nums"
                        aria-label={`Valor da linha ${index + 1}`}
                        aria-invalid={error?.amount !== undefined}
                        onChange={(event) =>
                          updateEntry(entry.key, { amountText: event.target.value })
                        }
                      />
                    </div>

                    <Button
                      type="button"
                      variant="ghost"
                      size="icon"
                      aria-label={`Remover linha ${index + 1}`}
                      disabled={entries.length <= 1}
                      onClick={() => removeEntry(entry.key)}
                    >
                      ✕
                    </Button>
                  </div>

                  {error?.amount !== undefined && (
                    <p role="alert" className="text-xs text-destructive">
                      {error.amount}
                    </p>
                  )}
                  {error?.amount === undefined && warning !== null && (
                    <p className="text-xs text-muted-foreground">{warning}</p>
                  )}
                  {error?.account !== undefined && error?.amount === undefined && (
                    <p role="alert" className="text-xs text-destructive">
                      {error.account}
                    </p>
                  )}
                </div>
              );
            })}

            <div className="flex flex-wrap gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={entries.length >= MAX_ENTRIES}
                onClick={() => addEntry('DEBIT')}
              >
                + Débito
              </Button>
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={entries.length >= MAX_ENTRIES}
                onClick={() => addEntry('CREDIT')}
              >
                + Crédito
              </Button>
            </div>
          </section>

          <TotalsPanel totals={totals} />

          <div className="flex flex-wrap items-center gap-2">
            <Button type="submit" disabled={submitting || secondsLeft > 0}>
              {submitting ? 'Enviando…' : secondsLeft > 0 ? `Aguarde ${secondsLeft}s` : 'Lançar'}
            </Button>
            <Button type="button" variant="ghost" onClick={resetForm} disabled={submitting}>
              Limpar
            </Button>
            <span className="text-xs text-muted-foreground">
              Enviar desbalanceado é permitido: a API responde 422 e a tela mostra o código.
            </span>
          </div>

          <IdempotencyNote
            keyValue={idempotency.key}
            reused={keyWillBeReused}
            hasAttempt={idempotency.attemptedHash !== null}
          />

          {feedback !== null && (
            <FeedbackPanel
              feedback={feedback}
              accountName={accountName}
              secondsLeft={secondsLeft}
            />
          )}

          {accounts.length === 0 && (
            <p className="text-sm text-muted-foreground">
              Nenhuma conta no plano de contas: sem conta, não há como lançar. Cadastre contas por
              fora desta tela.
            </p>
          )}
        </form>
      </CardContent>
    </Card>
  );
}

function SuggestionPanel({
  suggestion,
  suggestedAccountName,
  entries,
  applyTarget,
  onApplyTargetChange,
  onApply,
}: {
  suggestion: SuggestionView;
  suggestedAccountName: string | undefined;
  entries: FormEntry[];
  applyTarget: FormEntry | undefined;
  onApplyTargetChange: (key: string) => void;
  onApply: (accountId: string) => void;
}) {
  if (suggestion.kind === 'idle') {
    return (
      <p className="text-xs text-muted-foreground">
        Digite a descrição para receber uma sugestão de conta ({DEBOUNCE_LABEL} de espera).
      </p>
    );
  }

  if (suggestion.kind === 'loading') {
    return (
      <div className="flex flex-col gap-1" aria-live="polite" aria-busy="true">
        <Skeleton className="h-9 w-full" />
        <p className="text-xs text-muted-foreground">Consultando a sugestão…</p>
      </div>
    );
  }

  if (suggestion.kind === 'none') {
    return (
      <Alert aria-live="polite">
        <AlertTitle>Sem sugestão de conta</AlertTitle>
        <AlertDescription>
          O sugeridor não apontou conta
          {suggestion.confidence !== null && suggestion.confidence > 0
            ? ` (confiança ${formatConfidence(suggestion.confidence)} abaixo do limiar de 50%)`
            : ''}
          . Escolha a conta manualmente — o formulário segue liberado.
        </AlertDescription>
      </Alert>
    );
  }

  if (suggestion.kind === 'unavailable') {
    const reason =
      suggestion.reason === 'provider'
        ? 'O provedor de sugestão falhou (HTTP 502).'
        : suggestion.reason === 'rateLimited'
          ? 'A cota de sugestões estourou (HTTP 429).'
          : suggestion.reason === 'network'
            ? 'Não foi possível falar com o backend.'
            : `O backend respondeu ${suggestion.status ?? 'erro'}.`;
    return (
      <Alert aria-live="polite">
        <AlertTitle>Sugestão indisponível</AlertTitle>
        <AlertDescription>
          {reason} Você pode escolher a conta manualmente — o lançamento não depende da sugestão.
        </AlertDescription>
      </Alert>
    );
  }

  const target = applyTarget;
  const applicable = target !== undefined && canApplyAccountToLine(target, suggestion.accountId);

  return (
    <div className="flex flex-col gap-2 rounded-lg border bg-muted/30 p-2.5" role="status">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant="secondary">{formatConfidence(suggestion.confidence)}</Badge>
        <span className="text-sm font-medium">
          Sugestão: {suggestedAccountName ?? 'conta fora da lista atual'}
        </span>
      </div>
      {!canApplySuggestion(suggestion) ? null : (
        <div className="flex flex-wrap items-end gap-2">
          <div className="flex min-w-0 flex-1 flex-col gap-1">
            <Label htmlFor="apply-target" className="text-xs">
              Aplicar em
            </Label>
            <Select
              items={entries.map((entry, index) => ({
                value: entry.key,
                label: `Linha ${index + 1} · ${entry.direction === 'DEBIT' ? 'débito' : 'crédito'}`,
              }))}
              value={target?.key ?? ''}
              onValueChange={(value) => {
                if (typeof value === 'string') {
                  onApplyTargetChange(value);
                }
              }}
            >
              <SelectTrigger id="apply-target" className="w-full">
                <SelectValue placeholder="Escolha a linha" />
              </SelectTrigger>
              <SelectContent>
                {entries.map((entry, index) => (
                  <SelectItem key={entry.key} value={entry.key}>
                    Linha {index + 1} · {entry.direction === 'DEBIT' ? 'débito' : 'crédito'}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
          <Button
            type="button"
            size="sm"
            variant="outline"
            disabled={!applicable}
            onClick={() => onApply(suggestion.accountId)}
          >
            {applicable ? 'Usar sugestão' : 'Já aplicada'}
          </Button>
        </div>
      )}
    </div>
  );
}

function TotalsPanel({
  totals,
}: {
  totals: { debitCents: number; creditCents: number; differenceCents: number; balanced: boolean };
}) {
  return (
    <section
      aria-label="Totais do lançamento"
      className="grid grid-cols-1 gap-2 rounded-lg border bg-muted/30 p-2.5 text-sm sm:grid-cols-3"
    >
      <div className="flex flex-col">
        <span className="text-xs text-muted-foreground">Débitos</span>
        <span className="font-mono tabular-nums">{formatCents(totals.debitCents)}</span>
      </div>
      <div className="flex flex-col">
        <span className="text-xs text-muted-foreground">Créditos</span>
        <span className="font-mono tabular-nums">{formatCents(totals.creditCents)}</span>
      </div>
      <div className="flex flex-col">
        <span className="text-xs text-muted-foreground">Diferença (D − C)</span>
        <span className="flex items-center gap-2">
          <span className="font-mono tabular-nums">{formatSignedCents(totals.differenceCents)}</span>
          <Badge variant={totals.balanced ? 'secondary' : 'destructive'}>
            {totals.balanced ? 'fecha' : 'não fecha'}
          </Badge>
        </span>
      </div>
    </section>
  );
}

function IdempotencyNote({
  keyValue,
  reused,
  hasAttempt,
}: {
  keyValue: string;
  reused: boolean;
  hasAttempt: boolean;
}) {
  return (
    <p className="text-xs text-muted-foreground">
      <span className="font-medium">Idempotency-Key:</span>{' '}
      <span className="font-mono break-all">{keyValue}</span>
      {' — '}
      {reused
        ? 'mesmo conteúdo da última tentativa: a chave será reutilizada (retry seguro).'
        : hasAttempt
          ? 'o conteúdo mudou: a próxima tentativa usa uma chave nova.'
          : 'a primeira tentativa usa esta chave.'}
    </p>
  );
}

function FeedbackPanel({
  feedback,
  accountName,
  secondsLeft,
}: {
  feedback: PostFeedback;
  accountName: (accountId: string) => string | undefined;
  secondsLeft: number;
}) {
  const success = isSuccessFeedback(feedback);
  return (
    <Alert variant={success ? 'default' : 'destructive'} aria-live="polite">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={success ? 'secondary' : 'destructive'}>
          {httpBadgeLabel(feedback)}
        </Badge>
        <AlertTitle>{feedback.title}</AlertTitle>
      </div>
      <AlertDescription>
        <p>{feedback.message}</p>

        {feedback.retryAfterSeconds !== null && feedback.kind === 'rateLimited' && (
          <p className="mt-1">
            {secondsLeft > 0
              ? `Aguarde ${secondsLeft}s antes de tentar de novo.`
              : 'O tempo de espera terminou; tentar de novo é permitido.'}
          </p>
        )}

        {feedback.missingAccountIds.length > 0 && (
          <ul className="mt-1 list-disc pl-5 font-mono text-xs">
            {feedback.missingAccountIds.map((id) => (
              <li key={id}>{id}</li>
            ))}
          </ul>
        )}

        {feedback.transaction !== null && (
          <div className="mt-2 border-t pt-2">
            <TransactionSummary transaction={feedback.transaction} accountName={accountName} />
          </div>
        )}
      </AlertDescription>
    </Alert>
  );
}
