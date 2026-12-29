import { useEffect, useState } from 'react';
import { login } from '@/api';
import { Button } from '@/components/ui/button';
import type { DemoAccess } from '@/state/demoAccess';
import {
  demoEntryMessage,
  openDemoEntry,
  type DemoEntryFailure,
} from '@/state/demoEntry';

type DemoEntryState = { kind: 'connecting' } | { kind: 'failed'; failure: DemoEntryFailure };

/**
 * Entrada da demo: valida a API e a credencial pública antes de montar o app. Nunca mostra
 * o formulário de login; erro vira mensagem e botão de nova tentativa.
 */
export default function DemoEntryScreen({
  access,
  onReady,
}: {
  access: DemoAccess;
  onReady: () => void;
}) {
  const [state, setState] = useState<DemoEntryState>({ kind: 'connecting' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;

    void openDemoEntry(access, (credentials, signal) => login(credentials, { signal })).then(
      (result) => {
        if (cancelled) {
          return;
        }
        if (result.kind === 'ready') {
          onReady();
          return;
        }
        setState({ kind: 'failed', failure: result.failure });
      },
    );

    return () => {
      cancelled = true;
    };
  }, [access, attempt, onReady]);

  function retry() {
    setState({ kind: 'connecting' });
    setAttempt((value) => value + 1);
  }

  return (
    <main
      id="main-content"
      tabIndex={-1}
      className="mx-auto flex min-h-dvh max-w-md flex-col justify-center gap-4 px-4 outline-none"
    >
      <h1 className="text-base font-medium">LedgerLens</h1>
      {state.kind === 'connecting' ? (
        <p role="status" aria-live="polite" className="text-sm text-muted-foreground">
          iniciando a demo...
        </p>
      ) : (
        <div className="flex flex-col items-start gap-3">
          <p role="alert" className="text-sm leading-relaxed text-destructive">
            {demoEntryMessage(state.failure)}
          </p>
          <Button type="button" autoFocus onClick={retry}>
            Tentar de novo
          </Button>
        </div>
      )}
    </main>
  );
}
