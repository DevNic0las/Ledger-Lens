import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchTransactions } from '@/api';
import { ApiError } from '@/errors';
import type { Transaction } from '@/types';

const PAGE_SIZE = 10;

export type StatementState =
  | { kind: 'loading' }
  | { kind: 'loadingMore' }
  | { kind: 'ok' }
  | { kind: 'error'; message: string };

/**
 * Extrato por keyset (§6.4): `nextCursor` ausente é o fim — não há `total` para paginar.
 * Trocar o filtro de conta, ou o `refreshToken` (depois de um lançamento), recomeça do
 * primeiro cursor.
 *
 * O reload depois de um lançamento mantém as transações antigas na tela até a resposta
 * chegar: a lista pisca menos e nunca fica vazia no meio de um refresh.
 */
export function useStatement(
  accountId: string | null,
  refreshToken: number,
): {
  transactions: Transaction[];
  state: StatementState;
  hasMore: boolean;
  loadMore: () => void;
  reload: () => void;
} {
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [cursor, setCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [state, setState] = useState<StatementState>({ kind: 'loading' });
  const [localToken, setLocalToken] = useState(0);
  const hasData = useRef(false);
  const lastAccountId = useRef<string | null>(accountId);

  useEffect(() => {
    // Filtro novo é outra consulta: aí sim a lista antiga sai de cena.
    if (lastAccountId.current !== accountId) {
      lastAccountId.current = accountId;
      hasData.current = false;
      setTransactions([]);
    }

    let cancelled = false;
    (async () => {
      if (!hasData.current) {
        setState({ kind: 'loading' });
      }
      try {
        const page = await fetchTransactions({ limit: PAGE_SIZE, accountId });
        if (cancelled) {
          return;
        }
        hasData.current = true;
        setTransactions(page.items);
        setCursor(page.nextCursor);
        setHasMore(page.nextCursor !== null);
        setState({ kind: 'ok' });
      } catch (error) {
        if (cancelled) {
          return;
        }
        const message =
          error instanceof ApiError ? error.message : 'Falha de rede ao carregar o extrato.';
        setState((current) =>
          current.kind === 'ok' || current.kind === 'loadingMore'
            ? current
            : { kind: 'error', message },
        );
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [accountId, refreshToken, localToken]);

  const loadMore = useCallback(async () => {
    if (cursor === null) {
      return;
    }
    setState({ kind: 'loadingMore' });
    try {
      const page = await fetchTransactions({ limit: PAGE_SIZE, cursor, accountId });
      setTransactions((current) => {
        const seen = new Set(current.map((tx) => tx.id));
        const additions = page.items.filter((tx) => !seen.has(tx.id));
        return [...current, ...additions];
      });
      setCursor(page.nextCursor);
      setHasMore(page.nextCursor !== null);
      setState({ kind: 'ok' });
    } catch (error) {
      setState({
        kind: 'error',
        message: error instanceof ApiError ? error.message : 'Falha de rede ao carregar mais.',
      });
    }
  }, [accountId, cursor]);

  return {
    transactions,
    state,
    hasMore,
    loadMore: () => void loadMore(),
    reload: () => setLocalToken((token) => token + 1),
  };
}

export { PAGE_SIZE as STATEMENT_PAGE_SIZE };
