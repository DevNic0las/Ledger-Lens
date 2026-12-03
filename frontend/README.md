# LedgerLens — front de demonstração

Uma tela só, demonstrando o módulo de sugestão de conta do backend. Sem biblioteca de UI e
sem gestão de estado além do React: descrição → botão **Sugerir** → proposta de conta com
confiança, que o usuário pode aceitar ou trocar pelo select. A sugestão é proposta, nunca
categorização automática.

## Como rodar

1. Backend de pé (Postgres + API): na raiz do repositório,
   `docker compose up -d --wait` e depois `./mvnw spring-boot:run` (porta 8080).
2. Aqui, dentro de `frontend/`:

```
npm install
npm run dev
```

Abra o endereço que o Vite imprimir (padrão `http://localhost:5173`).

- `npm test` — teste da função que decide o estado da tela a partir da resposta.
- `npm run build` — checagem de tipos + bundle de produção em `dist/`.

## Provisional: "Confirmar" não grava nada

O botão **Confirmar** mostra a escolha na tela e nada mais. O backend registra transação por
`POST /transactions`, que exige header `Idempotency-Key` e corpo com lançamentos balanceados
(débitos = créditos, valor em centavos) — dados que esta tela não coleta, e fabricá-los
gravaria lixo no ledger. Enquanto não houver tela de transação completa (valor, direção,
lançamentos balanceados), "Confirmar" permanece provisório; o próprio painel de confirmação
avisa na tela que nada é gravado. Registrado em `docs/STATUS.md`.

## Como o front fala com o backend

Em dev, `vite.config.ts` encaminha `/accounts` e `/transactions` para `http://localhost:8080`
(proxy do Vite). O navegador fala só com a origem do Vite e o backend não precisa de CORS —
ele não foi alterado para esta demonstração. `npm run build` gera bundle estático sem proxy;
servir esse bundle em produção exigiria reverse proxy ou CORS no backend, fora do escopo.

## Dependências (registradas em 03/12/2026)

Runtime: `react` e `react-dom` 19.3.1. Dev: `typescript` 7.0.2, `vite` 8.4.1,
`@vitejs/plugin-react` 6.3.1, `vitest` 5.1.2, `@types/react` 19.3.3, `@types/react-dom`
19.3.0. Nenhuma outra dependência foi adicionada.
