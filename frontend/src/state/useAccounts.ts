import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchAccountPage } from '@/api';
import { ApiError } from '@/errors';
import type { Account, AccountPage } from '@/types';

/** Teto do backend para `size` (§6.1): uma chamada traz o plano de contas inteiro na demo. */
export const ACCOUNT_PAGE_SIZE = 200;

export type AccountsState =
  | { kind: 'loading' }
  | { kind: 'ok'; page: AccountPage }
  | { kind: 'error'; message: string };

/**
 * Lista o plano de contas com o saldo derivado (`balanceCents`, §6.1) e recarrega
 * quando `refreshToken` muda — é assim que a tela reflete um lançamento recém-gravado.
 *
 * Ao recarregar, os dados anteriores continuam disponíveis: sem isso, o painel de
 * feedback perderia os nomes das contas no exato instante em que mostra a transação
 * gravada (o reload zera a lista por um instante).
 */
export function useAccounts(refreshToken: number): {
  state: AccountsState;
  accounts: Account[];
  reload: () => void;
} {
  const [state, setState] = useState<AccountsState>({ kind: 'loading' });
  const [localToken, setLocalToken] = useState(0);
  const hasData = useRef(false);

  const load = useCallback(async () => {
    if (!hasData.current) {
      setState({ kind: 'loading' });
    }
    try {
      const page = await fetchAccountPage(0, ACCOUNT_PAGE_SIZE);
      hasData.current = true;
      setState({ kind: 'ok', page });
    } catch (error) {
      // Um refresh que falha mantém os dados anteriores na tela; só o primeiro erro os zera.
      setState((current) =>
        current.kind === 'ok'
          ? current
          : {
              kind: 'error',
              message:
                error instanceof ApiError ? error.message : 'Falha de rede ao listar contas.',
            },
      );
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load, refreshToken, localToken]);

  return {
    state,
    accounts: state.kind === 'ok' ? state.page.items : [],
    reload: () => setLocalToken((token) => token + 1),
  };
}
