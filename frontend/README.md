# LedgerLens — front

Front do LedgerLens: sugestão de conta (IA), plano de contas e extrato de transações,
consumindo a API do backend (`feat/transactions-filter-by-account`). React 19 + Vite 8 +
TypeScript strict + Tailwind 4 + componentes shadcn (base-ui). Sem biblioteca HTTP nem de
estado: `fetch` e hooks.

## Como rodar

1. Backend de pé (Postgres + API): na raiz do repositório,
   `docker compose up -d --wait` e depois `./mvnw spring-boot:run` (porta 8080).
2. Aqui, dentro de `frontend/`:

```
npm install
npm run dev
```

Abra o endereço que o Vite imprimir (padrão `http://localhost:5173`).

- `npm test` — testes unitários (formatação e estado da sugestão).
- `npm run lint` — checagem de tipos (`tsc --noEmit`).
- `npm run build` — checagem de tipos + bundle de produção em `dist/`.

## O que cada tela faz

- **Sugestão**: descrição → botão **Sugerir** → proposta de conta com confiança. A proposta
  é proposta, nunca categorização automática; o usuário pode trocar pelo select. "Confirmar"
  é provisório — o backend só grava por `POST /transactions`, que exige lançamentos
  balanceados que esta tela não coleta; nada é gravado.
- **Contas**: plano de contas com paginação OFFSET (`page`/`size`, `total` do backend),
  10 por página, botões Anterior/Próxima desabilitam nas pontas.
- **Extrato**: transações em ordem decrescente, paginação keyset — botão "Carregar mais"
  usa o `nextCursor` e some quando ele não vem mais. Filtro por conta (`accountId`):
  trocar o filtro recomeça do primeiro cursor. Estados de loading (skeleton), vazio e erro
  (com "Tentar de novo") nas duas listas.

## Contrato consumido

| Endpoint | Uso |
|---|---|
| `GET /accounts?page&size` | 200 `{items, page, size, total}`; 400 fora da faixa |
| `GET /transactions?cursor&limit&accountId` | 200 `{items, nextCursor?}` — `nextCursor` ausente = fim; 404 conta inexistente |
| `POST /transactions/suggest-account` | 200 `{accountId?, confidence}` — `accountId` omitido sem sugestão |

Erros 4xx/5xx em RFC 9457 (`application/problem+json`), traduzidos em `ApiError`
(`src/api.ts`). Dinheiro trafega em centavos (`long`) e é formatado só na exibição
(`src/lib/format.ts`): `12345` → `R$ 123,45`.

## Como o front fala com o backend

Em dev, `vite.config.ts` encaminha `/accounts` e `/transactions` para `http://localhost:8080`
(proxy do Vite). O navegador fala só com a origem do Vite e o backend não precisa de CORS —
ele não foi alterado. `npm run build` gera bundle estático sem proxy; servir esse bundle em
produção exigiria reverse proxy ou CORS no backend, fora do escopo.

## Dependências de UI (adicionadas em 05/12/2026)

Runtime: `tailwindcss` + `@tailwindcss/vite` (4.3.5), `@base-ui/react`, `class-variance-authority`,
`cn`, `lucide-react`, `tw-animate-css`, `shadcn`, `@fontsource-variable/geist` — instaladas pelo
`shadcn init`/`shadcn add`. Dev: `@types/node`. Componentes shadcn em `src/components/ui/`:
alert, badge, button, card, select, skeleton, table.
