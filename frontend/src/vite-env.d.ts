/// <reference types="vite/client" />

/** Variáveis de build do front (todas opcionais; valores entram no bundle). */
interface ImportMetaEnv {
  readonly VITE_API_URL?: string;
  /** "true" liga o aviso e o botão "Entrar como demo" no login. */
  readonly VITE_DEMO_MODE?: string;
  /** Credencial EXCLUSIVA da demo — pública no bundle, nunca uma credencial real. */
  readonly VITE_DEMO_USER?: string;
  /** Credencial EXCLUSIVA da demo — pública no bundle, nunca uma credencial real. */
  readonly VITE_DEMO_PASSWORD?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
