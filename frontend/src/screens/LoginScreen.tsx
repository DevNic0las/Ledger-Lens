import { useState, type FormEvent } from 'react';
import { login } from '@/api';
import { ApiError } from '@/errors';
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

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (submitting) {
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      // Sem timeout curto: o backend pode estar em cold start no primeiro acesso.
      await login({ username: username.trim(), password });
      onLoggedIn(username.trim(), password);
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

  const detail =
    error?.kind === 'rate-limit' && error.seconds !== null
      ? `${MESSAGES['rate-limit']} (aguarde ${error.seconds}s)`
      : MESSAGES[error?.kind ?? 'unexpected'];

  return (
    <main className="mx-auto flex min-h-dvh max-w-sm items-center px-4">
      <Card className="w-full">
        <CardHeader>
          <CardTitle>LedgerLens</CardTitle>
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
          </form>
        </CardContent>
      </Card>
    </main>
  );
}
