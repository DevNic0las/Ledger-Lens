import { describe, expect, it, vi } from 'vitest';
import { ApiError } from '@/errors';
import { demoAccessFromEnv } from './demoAccess';
import { DEMO_ENTRY_TIMEOUT_MS, demoEntryMessage, openDemoEntry } from './demoEntry';

const ENABLED = demoAccessFromEnv({
  VITE_DEMO_MODE: 'true',
  VITE_DEMO_USER: 'demo',
  VITE_DEMO_PASSWORD: 'demo',
});

describe('openDemoEntry', () => {
  it('falha sem chamar o login quando falta variável de demo', async () => {
    const login = vi.fn();
    const access = demoAccessFromEnv({
      VITE_DEMO_MODE: 'true',
      VITE_DEMO_USER: 'demo',
    });

    const result = await openDemoEntry(access, login);

    expect(login).not.toHaveBeenCalled();
    expect(result.kind).toBe('failed');
    if (result.kind === 'failed') {
      expect(result.failure).toEqual({ kind: 'missing-config' });
      expect(demoEntryMessage(result.failure)).toContain('VITE_DEMO_PASSWORD');
    }
  });

  it('trata API fora do ar como falha de rede', async () => {
    const login = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));

    const result = await openDemoEntry(ENABLED, login);

    expect(result).toEqual({ kind: 'failed', failure: { kind: 'network' } });
    if (result.kind === 'failed') {
      expect(demoEntryMessage(result.failure)).toContain('backend');
    }
  });

  it('trata 5xx do proxy como API indisponível', async () => {
    const login = vi.fn().mockRejectedValue(new ApiError(502, null));

    const result = await openDemoEntry(ENABLED, login);

    expect(result).toEqual({ kind: 'failed', failure: { kind: 'http', status: 502 } });
    if (result.kind === 'failed') {
      expect(demoEntryMessage(result.failure)).toContain('HTTP 502');
    }
  });

  it('para no timeout e pede para tentar de novo', async () => {
    const login = vi.fn(() => new Promise<void>(() => {}));

    const result = await openDemoEntry(ENABLED, login, { timeoutMs: 5 });

    expect(result).toEqual({ kind: 'failed', failure: { kind: 'timeout' } });
    if (result.kind === 'failed') {
      expect(demoEntryMessage(result.failure)).toContain('demorou');
    }
    expect(DEMO_ENTRY_TIMEOUT_MS).toBe(15000);
  });

  it('traduz 401 em credencial de demo recusada', async () => {
    const login = vi.fn().mockRejectedValue(new ApiError(401, null));

    const result = await openDemoEntry(ENABLED, login);

    expect(result).toEqual({ kind: 'failed', failure: { kind: 'unauthorized' } });
    if (result.kind === 'failed') {
      expect(demoEntryMessage(result.failure)).toContain('credencial de demo');
    }
  });

  it('mostra o Retry-After quando o login recebe 429', async () => {
    const login = vi
      .fn()
      .mockRejectedValue(new ApiError(429, { retryAfterSeconds: 7 }));

    const result = await openDemoEntry(ENABLED, login);

    expect(result).toEqual({
      kind: 'failed',
      failure: { kind: 'rate-limited', retryAfterSeconds: 7 },
    });
    if (result.kind === 'failed') {
      expect(demoEntryMessage(result.failure)).toContain('7s');
    }
  });

  it('retorna ready e entrega a credencial e um AbortSignal ao login', async () => {
    const login = vi.fn().mockResolvedValue(undefined);

    const result = await openDemoEntry(ENABLED, login);

    expect(result).toEqual({ kind: 'ready' });
    expect(login).toHaveBeenCalledWith(
      { username: 'demo', password: 'demo' },
      expect.any(AbortSignal),
    );
  });
});
