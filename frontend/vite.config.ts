import path from 'node:path';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

// O backend não tem CORS liberado (e não devemos alterá-lo): em dev, o servidor do Vite
// encaminha /accounts e /transactions para localhost:8080, então o navegador fala só com
// a própria origem. Regras de server.proxy, conforme docs do Vite 8.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  server: {
    proxy: {
      '/accounts': {
        target: 'http://localhost:8080',
        // O 401 do backend traz "WWW-Authenticate: Basic", e o Chrome reage a esse header
        // abrindo o popup nativo de autenticação em vez de entregar a resposta ao fetch —
        // o app nunca vê o 401 e não consegue tratar login/sessão expirada. Sem o header,
        // o 401 chega como JSON e o app decide (tela de login, mensagem de erro). O header
        // só serve para o prompt nativo do navegador, que esta demo não usa.
        configure: (proxy) => {
          proxy.on('proxyRes', (proxyRes) => {
            delete proxyRes.headers['www-authenticate'];
          });
        },
      },
      '/transactions': 'http://localhost:8080',
      // Importação de extrato (POST /imports, §6.7). Mesma regra do proxy acima.
      '/imports': 'http://localhost:8080',
    },
  },
  test: {
    environment: 'node',
  },
});
