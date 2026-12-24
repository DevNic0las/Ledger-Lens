/**
 * Modo demo da tela de login, vindo de variáveis de build (não de runtime):
 *
 * - `VITE_DEMO_MODE=true` liga o aviso e o botão "Entrar como demo";
 * - `VITE_DEMO_USER` / `VITE_DEMO_PASSWORD` são a credencial EXCLUSIVA da demo.
 *
 * Esses valores entram no bundle e são PÚBLICOS — nunca coloque aqui uma credencial real,
 * pela mesma razão pela qual `DEMO_USER`/`DEMO_PASSWORD` do backend não têm default.
 * Sem o modo ligado (ou sem credencial completa), nada aparece na tela.
 */
export type DemoAccess = {
  enabled: boolean;
  username: string;
  password: string;
};

type DemoEnv = {
  VITE_DEMO_MODE?: string;
  VITE_DEMO_USER?: string;
  VITE_DEMO_PASSWORD?: string;
};

export function demoAccessFromEnv(env: DemoEnv): DemoAccess {
  const username = (env.VITE_DEMO_USER ?? '').trim();
  const password = env.VITE_DEMO_PASSWORD ?? '';
  const enabled = env.VITE_DEMO_MODE === 'true' && username !== '' && password !== '';
  return {
    enabled,
    username: enabled ? username : '',
    password: enabled ? password : '',
  };
}
