import { useState, type FormEvent } from 'react';
import { login } from '@/api';
import { ApiError } from '@/errors';
import { demoAccessFromEnv } from '@/state/demoAccess';
import { QUIET_LINK_CLASS } from '@/lib/linkStyles';
import { SiteLink } from '@/components/SiteLink';
import { Button } from '@/components/ui/button';
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
} from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';

/**
 * Variáveis de build: o modo demo só aparece quando VITE_DEMO_MODE=true e a credencial
 * exclusiva da demo veio no build (ela é pública no bundle — ver state/demoAccess.ts).
 */
const DEMO = demoAccessFromEnv(import.meta.env);

type LoginError =
  | { kind: 'invalid' }
  | { kind: 'rate-limit'; seconds: number | null }
  | { kind: 'network' }
  | { kind: 'unexpected'; message: string };

const MESSAGES: Record<LoginError['kind'], string> = {
  invalid: 'Usuário ou senha inválidos.',
  'rate-limit': 'Muitas requisições, tente novamente em alguns segundos.',
  network: 'Não foi possível falar com o backend. Ele pode estar iniciando — tente de novo.',
  unexpected: 'Erro inesperado.',
};

export function LoginScreen({ onLoggedIn }: { onLoggedIn: (username: string, password: string) => void }) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<LoginError | null>(null);

  async function doLogin(user: string, pass: string) {
    if (submitting) {
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      // Sem timeout curto: o backend pode estar em cold start no primeiro acesso.
      await login({ username: user.trim(), password: pass });
      onLoggedIn(user.trim(), pass);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setError({ kind: 'invalid' });
      } else if (err instanceof TypeError) {
        setError({ kind: 'network' });
      } else if (err instanceof ApiError && err.status === 429) {
        const seconds = err.problem !== null && 'retryAfterSeconds' in err.problem
          ? (err.problem as { retryAfterSeconds?: unknown }).retryAfterSeconds
          : null;
        setError({ kind: 'rate-limit', seconds: typeof seconds === 'number' ? seconds : null });
      } else {
        setError({ kind: 'unexpected', message: err instanceof Error ? err.message : 'erro desconhecido' });
      }
    } finally {
      setSubmitting(false);
    }
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    await doLogin(username, password);
  }

  /** Preenche o formulário com a credencial da demo e entra. */
  function handleDemo() {
    setUsername(DEMO.username);
    setPassword(DEMO.password);
    void doLogin(DEMO.username, DEMO.password);
  }

  const detail =
    error?.kind === 'rate-limit' && error.seconds !== null
      ? `${MESSAGES['rate-limit']} (aguarde ${error.seconds}s)`
      : MESSAGES[error?.kind ?? 'unexpected'];

  return (
    <main
      id="main-content"
      tabIndex={-1}
      className="mx-auto flex min-h-dvh max-w-sm flex-col items-center justify-center gap-4 px-4 py-10 outline-none"
    >
      <Card className="w-full">
        <CardHeader>
          <h1 className="font-heading text-base leading-snug font-medium">LedgerLens</h1>
          <CardDescription>Entre com as credenciais da demo.</CardDescription>
        </CardHeader>
        <CardContent>
          <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
            <div className="flex flex-col gap-2">
              <Label htmlFor="username">Usuário</Label>
              <Input
                id="username"
                name="username"
                autoComplete="username"
                value={username}
                onChange={(event) => setUsername(event.target.value)}
                disabled={submitting}
                required
              />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="password">Senha</Label>
              <Input
                id="password"
                name="password"
                type="password"
                autoComplete="current-password"
                value={password}
                onChange={(event) => setPassword(event.target.value)}
                disabled={submitting}
                required
              />
            </div>

            {error !== null && (
              <p role="alert" className="text-sm text-destructive">
                {detail}
              </p>
            )}

            <Button type="submit" disabled={submitting || username.trim() === '' || password === ''}>
              {submitting ? 'Entrando…' : 'Entrar'}
            </Button>

            {DEMO.enabled && (
              <Alert>
                <AlertTitle>Modo demonstração</AlertTitle>
                <AlertDescription>
                  <p>
                    Credencial da demo: usuário{' '}
                    <span className="font-mono">{DEMO.username}</span>, senha{' '}
                    <span className="font-mono">{DEMO.password}</span>.
                  </p>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    className="mt-2"
                    disabled={submitting}
                    onClick={handleDemo}
                  >
                    {submitting ? 'Entrando…' : 'Entrar como demo'}
                  </Button>
                </AlertDescription>
              </Alert>
            )}
          </form>
        </CardContent>
      </Card>
      <nav aria-label="Links do site" className="flex items-center gap-3 text-sm text-muted-foreground">
        <SiteLink href="/" className={QUIET_LINK_CLASS}>
          Início
        </SiteLink>
        <span aria-hidden="true">·</span>
        <SiteLink href="/sobre" className={QUIET_LINK_CLASS}>
          Sobre o projeto
        </SiteLink>
      </nav>
    </main>
  );
}
