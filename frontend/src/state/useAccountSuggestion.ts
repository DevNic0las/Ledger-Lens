import { useEffect, useRef, useState } from 'react';
import { suggestAccount } from '@/api';
import { decideSuggestion, shouldSuggest, type SuggestionView } from '@/state/suggestion';

/** Debounce pedido na decisão da demo: a sugestão sai ~400 ms depois da última tecla. */
export const SUGGEST_DEBOUNCE_MS = 400;

/**
 * Chama POST /transactions/suggest-account com debounce e descarta resposta obsoleta.
 *
 * Corrida: cada mudança de descrição incrementa um número de sequência. Quando a
 * resposta chega, ela só vira estado se ainda for a da sequência corrente — resposta
 * de uma descrição antiga nunca sobrescreve a atual. Descrição vazia (ou acima de 200)
 * nunca chama a API.
 */
export function useAccountSuggestion(description: string): SuggestionView {
  const [view, setView] = useState<SuggestionView>({ kind: 'idle' });
  const sequence = useRef(0);

  useEffect(() => {
    const current = ++sequence.current;

    if (!shouldSuggest(description)) {
      setView({ kind: 'idle' });
      return;
    }

    setView({ kind: 'loading' });
    const timer = setTimeout(() => {
      void suggestAccount(description.trim()).then((outcome) => {
        if (sequence.current !== current) {
          return; // resposta de uma descrição que não é mais a atual
        }
        setView(decideSuggestion(outcome));
      });
    }, SUGGEST_DEBOUNCE_MS);

    return () => clearTimeout(timer);
  }, [description]);

  return view;
}
