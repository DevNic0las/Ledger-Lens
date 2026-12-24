import { describe, expect, it } from 'vitest';
import { demoAccessFromEnv } from './demoAccess';

describe('demoAccessFromEnv', () => {
  it('sem VITE_DEMO_MODE fica desligado, mesmo com usuário e senha presentes', () => {
    const access = demoAccessFromEnv({ VITE_DEMO_USER: 'demo', VITE_DEMO_PASSWORD: 'demo' });

    expect(access.enabled).toBe(false);
    expect(access.username).toBe('');
    expect(access.password).toBe('');
  });

  it('liga com VITE_DEMO_MODE=true e as credenciais do build', () => {
    const access = demoAccessFromEnv({
      VITE_DEMO_MODE: 'true',
      VITE_DEMO_USER: 'demo',
      VITE_DEMO_PASSWORD: 'senha-da-demo',
    });

    expect(access.enabled).toBe(true);
    expect(access.username).toBe('demo');
    expect(access.password).toBe('senha-da-demo');
  });

  it('não liga com qualquer outro valor além de "true"', () => {
    expect(
      demoAccessFromEnv({ VITE_DEMO_MODE: '1', VITE_DEMO_USER: 'demo', VITE_DEMO_PASSWORD: 'demo' })
        .enabled,
    ).toBe(false);
    expect(
      demoAccessFromEnv({ VITE_DEMO_MODE: 'TRUE', VITE_DEMO_USER: 'demo', VITE_DEMO_PASSWORD: 'demo' })
        .enabled,
    ).toBe(false);
  });

  it('não liga sem usuário ou sem senha (evita botão que não funciona)', () => {
    expect(demoAccessFromEnv({ VITE_DEMO_MODE: 'true', VITE_DEMO_PASSWORD: 'demo' }).enabled).toBe(false);
    expect(demoAccessFromEnv({ VITE_DEMO_MODE: 'true', VITE_DEMO_USER: 'demo' }).enabled).toBe(false);
  });

  it('não liga com credencial em branco', () => {
    expect(
      demoAccessFromEnv({ VITE_DEMO_MODE: 'true', VITE_DEMO_USER: '  ', VITE_DEMO_PASSWORD: 'demo' })
        .enabled,
    ).toBe(false);
  });
});
