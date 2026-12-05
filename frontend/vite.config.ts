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
      '/accounts': 'http://localhost:8080',
      '/transactions': 'http://localhost:8080',
    },
  },
  test: {
    environment: 'node',
  },
});
