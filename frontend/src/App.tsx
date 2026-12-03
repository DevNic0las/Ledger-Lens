import { useCallback, useEffect, useState } from 'react';
import { fetchAccounts, suggestAccount, type Account } from './api';
import { decideScreenState, type ScreenState } from './state/screenState';

/**
 * Única tela da demonstração: descrição → botão "Sugerir" → resultado.
 * A sugestão é proposta, nunca categorização automática: em qualquer estado com
 * resultado o usuário troca a conta pelo select. "Confirmar" é provisório — o backend
 * só grava transação via POST /transactions, que exige lançamentos balanceados que
 * esta tela não coleta; nada é gravado (ver README do frontend e docs/STATUS.md).
 */

type Phase = 'idle' | 'loading' | 'result';

const MAX_DESCRIPTION_LENGTH = 200; // mesmo limite validado pelo backend (400 acima disso)

function accountById(accounts: Account[] | null, id: string | null): Account | undefined {
  if (accounts === null || id === null) {
    return undefined;
  }
  return accounts.find((account) => account.id === id);
}

function confidencePercent(confidence: number): string {
  return `${Math.round(confidence * 100)}%`;
}

export default function App() {
  const [description, setDescription] = useState('');
  const [phase, setPhase] = useState<Phase>('idle');
  const [result, setResult] = useState<ScreenState | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [confirmed, setConfirmed] = useState<{ accountId: string; name: string } | null>(null);
  const [accounts, setAccounts] = useState<Account[] | null>(null);
  const [accountsError, setAccountsError] = useState(false);

  const loadAccounts = useCallback(async () => {
    setAccountsError(false);
    try {
      setAccounts(await fetchAccounts());
    } catch {
      setAccountsError(true);
    }
  }, []);

  useEffect(() => {
    void loadAccounts();
  }, [loadAccounts]);

  const canSuggest = description.trim().length > 0 && phase !== 'loading';

  async function requestSuggestion() {
    if (!canSuggest) {
      return;
    }
    setPhase('loading');
    setConfirmed(null);
    const outcome = await suggestAccount(description.trim());
    const state = decideScreenState(outcome);
    setResult(state);
    setSelectedId(state.kind === 'suggestion' ? state.accountId : null);
    setPhase('result');
  }

  const sortedAccounts = accounts === null ? [] : [...accounts].sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));
  const chosen = accountById(accounts, selectedId);
  const suggested = result !== null && result.kind === 'suggestion' ? accountById(accounts, result.accountId) : undefined;

  return (
    <main className="page">
      <h1>LedgerLens — Sugestão de conta</h1>
      <p className="subtitle">
        Descreva o lançamento e receba uma proposta de conta. A proposta é só um palpite do
        sugeridor: você decide.
      </p>

      {accountsError && (
        <div className="panel panel--warn" role="alert">
          <p>Não foi possível carregar a lista de contas.</p>
          <button type="button" className="button button--secondary" onClick={() => void loadAccounts()}>
            Tentar de novo
          </button>
        </div>
      )}

      <form
        className="card"
        onSubmit={(event) => {
          event.preventDefault();
          void requestSuggestion();
        }}
      >
        <label htmlFor="description">Descrição do lançamento</label>
        <input
          id="description"
          type="text"
          value={description}
          maxLength={MAX_DESCRIPTION_LENGTH}
          onChange={(event) => setDescription(event.target.value)}
          placeholder="Ex.: padaria da esquina, 12 de maio"
          autoComplete="off"
          disabled={phase === 'loading'}
        />

        <button type="submit" className="button" disabled={!canSuggest}>
          {phase === 'loading' ? 'Consultando…' : 'Sugerir'}
        </button>
      </form>

      <section className="result" aria-live="polite" aria-busy={phase === 'loading'}>
        {phase === 'idle' && (
          <p className="hint">O resultado da sugestão aparece aqui.</p>
        )}

        {phase === 'loading' && (
          <div className="panel">
            <span className="spinner" aria-hidden="true" />
            <p>Consultando o sugeridor… pode levar de 1 a 5 segundos.</p>
          </div>
        )}

        {phase === 'result' && result !== null && (
          <>
            {result.kind === 'suggestion' && (
              <div className="panel panel--ok">
                <p className="panel-title">Sugestão</p>
                <p className="account-name">
                  {suggested !== undefined ? suggested.name : `Conta não listada (${result.accountId})`}
                </p>
                <p className="meta">Confiança: {confidencePercent(result.confidence)}</p>
              </div>
            )}

            {result.kind === 'noSuggestion' && (
              <div className="panel panel--warn">
                <p className="panel-title">Sem sugestão</p>
                <p>
                  O sugeridor não reconheceu esta descrição
                  {result.confidence !== null && (
                    <> — confiança de {confidencePercent(result.confidence)}, abaixo do limite de 50%</>
                  )}
                  . Escolha a conta manualmente:
                </p>
              </div>
            )}

            {result.kind === 'error' && (
              <div className="panel panel--error" role="alert">
                <p className="panel-title">Erro</p>
                <p>
                  {result.status === null
                    ? 'Não foi possível falar com o backend (falha de rede ou backend fora do ar).'
                    : `O backend respondeu ${result.status}. Verifique se ele está de pé e tente de novo.`}
                </p>
                <button type="button" className="button button--secondary" onClick={() => void requestSuggestion()}>
                  Tentar de novo
                </button>
              </div>
            )}

            {result.kind !== 'error' && (
              <>
                <div className="swap">
                  <label htmlFor="account-select">Conta escolhida</label>
                  <select
                    id="account-select"
                    value={selectedId ?? ''}
                    onChange={(event) => {
                      setSelectedId(event.target.value === '' ? null : event.target.value);
                      setConfirmed(null);
                    }}
                  >
                    <option value="" disabled>
                      {accounts === null ? 'Carregando contas…' : 'Escolha uma conta…'}
                    </option>
                    {sortedAccounts.map((account) => (
                      <option key={account.id} value={account.id}>
                        {account.name} ({account.currency}, {account.type.toLowerCase()})
                      </option>
                    ))}
                  </select>
                </div>

                <button
                  type="button"
                  className="button"
                  disabled={selectedId === null}
                  onClick={() => {
                    if (selectedId !== null && chosen !== undefined) {
                      setConfirmed({ accountId: selectedId, name: chosen.name });
                    }
                  }}
                >
                  Confirmar
                </button>
                <p className="demo-note">Demonstração: nada é gravado.</p>

                {confirmed !== null && (
                  <div className="panel panel--ok" role="status">
                    <p>
                      Escolha registrada nesta tela: <strong>{confirmed.name}</strong>
                      {result.kind === 'suggestion' && confirmed.accountId !== result.accountId
                        ? ' (trocou a sugestão)'
                        : ''}
                      .
                    </p>
                  </div>
                )}
              </>
            )}
          </>
        )}
      </section>
    </main>
  );
}
