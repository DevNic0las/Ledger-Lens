# LedgerLens — front

Páginas públicas **index** e **sobre** do LedgerLens e tela de produto **Lançar transação**:
lançamento de dupla entrada com idempotência, sugestão de conta e extrato, consumindo a API do
backend conforme o contrato em [`docs/api-contract.md`](../docs/api-contract.md) (commit
`88387ac`).

React 19 + Vite 8 + TypeScript strict + Tailwind 4 + componentes shadcn (base-ui).
Sem biblioteca HTTP, de estado ou de roteamento: `fetch`, hooks e History API.

## Como rodar

1. Backend de pé (Postgres + API): na raiz do repositório,
   `docker compose up -d --wait` e depois `./mvnw spring-boot:run` (porta 8080),
   com o perfil `dev` e `DEMO_USER`/`DEMO_PASSWORD` definidos (a demo usa `demo`/`demo`).
2. Aqui, dentro de `frontend/`:

```
npm install
npm run dev
```

Abra o endereço que o Vite imprimir (padrão `http://localhost:5173`): a raiz é a página
index. O botão **Abrir demo** leva a `/app?demo=1`. Com `VITE_DEMO_MODE=true` e
`VITE_DEMO_USER`/`VITE_DEMO_PASSWORD` definidos no build, a tela valida a API e a credencial
antes de entrar, sem passar pelo formulário. Se a configuração faltar ou a API não responder,
`/app?demo=1` mostra uma mensagem e o botão **Tentar de novo**, sem cair no login. A credencial
manual de `/app` fica **só em memória**: recarregar a aba volta ao login.

- `npm test` — testes unitários (rotas, entrada da demo, dinheiro, idempotência, feedback por
  `code`, sugestão, formulário).
- `npm run lint` — checagem de tipos (`tsc --noEmit`).
- `npm run build` — checagem de tipos + bundle de produção em `dist/`.
- `.env.example` traz todas as variáveis de build. Copie para `.env.local` em dev (ignorado
  pelo git) e preencha também no build do Cloudflare Pages. `VITE_API_URL` fica vazio em dev
  (proxy do Vite) e recebe a URL pública da API em produção.

## Variáveis de build

| Variável | Para que serve |
|---|---|
| `VITE_API_URL` | URL pública da API em produção; vazio em dev (proxy do Vite). |
| `VITE_DEMO_MODE` | `"true"` liga o aviso e o botão **"Entrar como demo"** no login e, junto com as duas variáveis abaixo, a entrada direta em `/app?demo=1`. |
| `VITE_DEMO_USER` | Usuário da demo, exibido no aviso e usado no login de demo e na entrada direta. |
| `VITE_DEMO_PASSWORD` | Senha da demo, exibida no aviso e usada no login de demo e na entrada direta. |

> **As variáveis `VITE_*` entram no bundle e são públicas.** `VITE_DEMO_USER` e
> `VITE_DEMO_PASSWORD` devem conter apenas a credencial exclusiva da demo — mesmo critério
> do `DEMO_USER`/`DEMO_PASSWORD` do backend, que não tem default. Nunca coloque nelas uma
> credencial real. Para uso local, copie `.env.example` para `.env.local` (ignorado pelo git)
> e reinicie `npm run dev`; o Vite só substitui `VITE_*` no boot.
>
> Em **Cloudflare Pages**, configure as mesmas variáveis no build (Production e, se usar,
> Preview): `VITE_API_URL` com a URL pública da API, `VITE_DEMO_MODE=true` e
> `VITE_DEMO_USER`/`VITE_DEMO_PASSWORD` iguais às do backend. Variáveis `VITE_*` são assadas
> no bundle, então mudar uma exige novo deploy.
>
> Na entrada de `/app?demo=1`, o frontend chama `GET /accounts?page=0&size=1` com a credencial
> de demo, com timeout de 15 s. API fora do ar, timeout, 401, 429 ou variável ausente viram
> mensagem e **Tentar de novo**; o formulário de login não aparece nesse fluxo.

## Páginas

Rotas limpas via History API (`src/routes.ts`, `src/state/router.ts`), sem biblioteca nova.

| Rota | Conteúdo |
|---|---|
| `/` | Index: problema, solução de dupla entrada, IA com o teste manual de 03/12/2026, decisões técnicas e links. Estática, sem chamadas à API. |
| `/sobre` | Arquitetura em camadas, limitações da demo e links. Estática, sem chamadas à API. |
| `/app` | Área autenticada: login (credencial em memória) ou tela de lançamento. |
| `/app?demo=1` | Entrada direta da demo: mostra "iniciando a demo...", valida a API e a credencial pública e só então abre a tela de lançamento. Sem `VITE_DEMO_*`, com API fora do ar, timeout, 401 ou 429, mostra mensagem e **Tentar de novo**, sem formulário de login. |
| qualquer outra | Fallback 404 com links para o início e a demo. |

- `SiteLink` mantém `<a href>` de verdade e intercepta só o clique simples em caminho interno
  (Ctrl/Cmd/clique do meio continuam abrindo em nova aba). Back/forward usam `popstate`.
- `useRoute` lê `window.location`; `App` deriva `document.title` e a meta description da rota.
  Depois de uma troca de rota ou de sessão, o foco vai para o `<main id="main-content">`
  (inclusive nas telas de login e do app); home, sobre e 404 têm skip link.
- Em `/app?demo=1`, a tentativa é feita pelo `DemoEntryScreen`; falha vira mensagem e botão
  **Tentar de novo**, sem login. **Sair** substitui a URL por `/app`, sem o parâmetro que faz a
  entrada direta, para não reentrar em seguida.
- `public/_redirects` (`/* /index.html 200`) faz o Cloudflare Pages servir o bundle estático em
  `/sobre` e `/app` quando a URL é aberta direto.
- A index e a página sobre usam só HTML semântico, tipografia, divisórias e um exemplo em tabela.
  Os componentes decorativos da criação anterior (`grid-pattern`, `shine-border`, `bento-grid` e
  `ProductPreview`) foram removidos.
- Os exemplos da IA na index vieram do teste manual de 03/12/2026: `supermercado extra compra
  do mes` aponta para `Mercado` com confiança `0.95`; `PIX JOÃO` fica com `0.45`, abaixo do
  limiar de `0.5`, e sem conta sugerida.

## A tela

Duas colunas em telas grandes (≥1024px) e empilhada no mobile. Abas no topo alternam
**Lançar** e **Importar extrato**; as colunas de contas e extrato valem para as duas:

| Esquerda (aba Lançar) | Direita |
|---|---|
| formulário **Lançar transação** | **Contas** (com saldo derivado) |
| linhas de débito/crédito, sugestão, totais, feedback | **Extrato** (keyset, filtro por conta) |

| Esquerda (aba Importar extrato) | Direita |
|---|---|
| tela **Importar extrato** (abaixo) | mesmas **Contas** e **Extrato** |

### Importação de extrato (POST /imports, §6.7)

- **Aviso fixo**: "Demonstração: não envie extratos reais." A imagem vai para um modelo de
  visão de provedor externo.
- **Upload** por botão ou arrastar-e-soltar; o cliente valida tipo (`image/png`, `image/jpeg`,
  `image/webp`) e tamanho (máx. 5 MB) antes de chamar a API.
- **Usar extrato de exemplo** envia `public/extrato-exemplo.png`, imagem fictícia versionada
  com dados inventados.
- **Leitura** leva ~10s: mensagem de progresso com cronômetro e controles desabilitados.
- **Revisão editável** das linhas lidas (`lines` do contrato: `date`, `description`,
  `amount`, `type` `INCOME`/`EXPENSE`, `balance` anulável): editar, remover e adicionar
  linhas. Linhas citadas em `warnings` ganham destaque e mostram a mensagem.
- **Resumo**: total de entradas, de saídas e conferência de saldo recalculada ao editar
  (linha a linha quando todas têm `balance`; senão com `saldoInicial`/`saldoFinal` — os
  mesmos parâmetros opcionais enviados ao backend).
- **CSV genérico**: `data;descricao;valor;tipo`, valor com vírgula decimal, UTF-8 com BOM,
  checkbox para incluir o cabeçalho.
- **Erros por `code`** (`state/importFeedback.ts`): 413 arquivo grande, 415 formato,
  422 imagem ilegível (tente um print mais nítido), 429 limite de uso com `Retry-After`,
  502/504 serviço de leitura indisponível ou lento, 401 sessão expirada (fora do modo demo).
- **Nada é persistido**: a imagem e as linhas vivem só na memória do componente — sem
  localStorage, sessionStorage ou IndexedDB; nada financeiro é logado.
- No modo demo do backend o POST é público; com credencial em memória ela vai no header
  mesmo assim, então a tela funciona nos dois modos.

### Formulário de lançamento

- **Linhas dinâmicas**: conta (select), direção (`Débito`/`Crédito`), valor em reais.
  Adicionar/remover linha; a linha nasce sem conta e sem valor.
- **Dinheiro sempre em centavos**: o texto digitado é convertido para `long` de centavos
  no envio (`parseBrlToCents`, com `BigInt` — nada de `parseFloat`). Aceita `1.234,56`,
  `1234,56` e `1234,5`; o ponto é sempre milhar e a vírgula sempre decimal, então `1.23`
  é recusado em vez de interpretado errado.
- **Totais em tempo real**: débitos, créditos e diferença (D − C), com badge `fecha`/`não fecha`.
- **O formulário PODE enviar desbalanceado**, com valor zero/negativo ou com uma linha só:
  é assim que a demo mostra o 422 real da API. Só bloqueia o que não é representável
  (descrição em branco, linha sem conta, valor que não é número).

### Sugestão de conta

- `POST /transactions/suggest-account` com **debounce de 400 ms** enquanto a descrição é digitada.
- Mostra a conta sugerida e a confiança (nos testes manuais de 03/12/2026: `supermercado extra
  compra do mes` → `Mercado`, confiança `0.95`; `PIX JOÃO` → sem conta, confiança `0.45`) e
  permite **aplicar a sugestão a uma linha**; o usuário sempre pode trocar pelo select.
- **Nunca chama a API para descrição vazia** (ou acima de 200 caracteres).
- **Resposta obsoleta é descartada**: cada mudança de descrição incrementa uma sequência e
  só a resposta da sequência corrente vira estado (sem corrida entre requisições).
- `200` sem `accountId` (abaixo do limiar) → “sem sugestão”; `502`
  (`SUGGESTION_PROVIDER_UNAVAILABLE`), `429` ou falha de rede → “sugestão indisponível”.
  Em todos esses casos **o formulário continua liberado**.

### Idempotência

- A chave é gerada com `crypto.randomUUID()` ao abrir/limpar o formulário e vai no header
  `Idempotency-Key`.
- **Retry com o mesmo conteúdo reutiliza a mesma chave** — é o que faz o backend devolver a
  transação original (200) em vez de gravar duas vezes. A tela mostra a chave corrente e se
  ela será reutilizada.
- **Qualquer campo alterado depois de uma tentativa gera chave nova**, e uma nova chave
  também é gerada após 201/200 (a próxima transação é outra) e após 409 (a chave está presa
  ao conteúdo antigo).
- A tentativa pendente (`{key, contentHash}`) é gravada em `sessionStorage` **antes** do
  envio, então **recarregar a aba não perde a chave**: ao abrir o formulário, o mesmo conteúdo
  reusa a chave e o backend responde 200. Conteúdo diferente muda o hash e renova a chave.
- 201/200/409 **apagam** a tentativa pendente; falha de rede, timeout, 5xx, 422, 429, 400 e
  401 a **mantêm** (em 422, editar o conteúdo muda o hash e renova).
- Todo acesso ao `sessionStorage` é `try/catch`: em modo privado, cota cheia ou storage
  bloqueado o app funciona sem persistência. Limite restante: **fechar a aba** antes da
  resposta perde a chave.
- A identidade do backend compara `description` **byte a byte (sem trim)** e o multiconjunto
  de `(accountId, direction, amountCents)`. Por isso o corpo é montado uma vez e reenviado
  exatamente igual, e a descrição vai como digitada.

### Feedback por status e `code`

A tela decide pelo **`code`** do problem+json (contrato §5), nunca pelo texto, e mostra o
diagnóstico cru em badge (`HTTP 422 · TRANSACTION_UNBALANCED`) — é o diferencial da demo:

| Resposta | `code` | Feedback na tela |
|---|---|---|
| 201 | — | “Lançamento registrado” + transação devolvida |
| 200 | — | “Esta transação já havia sido registrada” + **transação original** (id/data/descrição/lançamentos) |
| 409 | `IDEMPOTENCY_KEY_CONFLICT` | conflito de chave; a chave é renovada e é possível reenviar |
| 422 | `TRANSACTION_UNBALANCED` | “Débitos ≠ créditos” |
| 422 | `TRANSACTION_ACCOUNT_NOT_FOUND` | lista os `missingAccountIds` |
| 422 | `TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE` | exige valor > 0 |
| 422 | `TRANSACTION_TOO_FEW_ENTRIES` | exige dois lançamentos |
| 429 | `RATE_LIMITED` | mostra o `Retry-After`/`retryAfterSeconds`, desabilita o envio até o fim da espera e **não repete em laço** |
| 401 | `UNAUTHORIZED` | desloga (handler em `api.ts`) |
| 400 | `INVALID_REQUEST_BODY`, `MALFORMED_REQUEST_BODY`, `MISSING_HEADER` | mostra a mensagem do backend |

Sem `code` (contrato §5.2), a decisão cai no status (400/409/429/5xx).

### Contas e extrato

- **Contas**: `GET /accounts` com `size=200` (teto do backend) e **`balanceCents` de cada
  item** (§6.1) — o saldo é derivado e pode ser negativo; `GET /accounts/{id}` não tem saldo
  e não é usado. Clicar numa conta filtra o extrato; clicar de novo volta a “todas”.
- **Extrato**: `GET /transactions?limit&cursor&accountId` (keyset). `nextCursor` ausente = fim
  (não existe `total`). A transação aparece uma vez com todos os lançamentos, inclusive os de
  outras contas.
- Depois de um lançamento bem-sucedido, saldo e extrato recarregam automaticamente
  (`refreshToken`), mantendo o conteúdo anterior na tela durante o refresh.

## Contrato consumido

| Endpoint | Uso |
|---|---|
| `GET /accounts?page&size` | 200 `{items, page, size, total}` com `balanceCents` por item; 400 `INVALID_PAGINATION` |
| `GET /transactions?cursor&limit&accountId` | 200 `{items, nextCursor?}` — ausente = fim; 404 `ACCOUNT_NOT_FOUND` |
| `POST /transactions` | header `Idempotency-Key` obrigatório; 201 gravado, 200 repetido, 409/422/429/400 |
| `POST /transactions/suggest-account` | 200 `{accountId?, confidence}`; 502 `SUGGESTION_PROVIDER_UNAVAILABLE`; 429 |

Erros 4xx/5xx em RFC 9457 (`application/problem+json`), traduzidos em `ApiError`, que
carrega `status`, `code`, `missingAccountIds` e `retryAfterSeconds` (`src/errors.ts`).

## Código

```
src/
  api.ts                  fetch + parse defensivo das respostas
  errors.ts               Problem (RFC 9457 + code/message) e ApiError
  types.ts                tipos do contrato (dinheiro em centavos)
  routes.ts               pathname → rota, entrada da demo, título/descrição
  lib/
    money.ts              BRL ↔ centavos com BigInt (parse e formatação)
    format.ts             formatação de exibição (R$, data, confiança, tipo, direção)
    links.ts              URL do repositório
  state/
    idempotency.ts        quando reusar vs. gerar nova chave
    postFeedback.ts       status/code → feedback da tela (+ badge HTTP)
    suggestion.ts         decisão da sugestão (com conta / abaixo do limiar / erro)
    transactionForm.ts    modelo do formulário: totais, validação, request
    useAccountSuggestion.ts  debounce de 400 ms + descarte de resposta obsoleta
    useAccounts.ts / useStatement.ts  carregamento das listas
    router.ts             History API (pushState + popstate + evento interno)
    useRoute.ts           assina a URL e espelha a rota
    demoEntry.ts          valida config + login da demo, timeout e erros tipados
    session.ts            Basic em memória (nunca persistido)
  components/
    SiteLink.tsx          <a href> com navegação SPA em clique simples
    layout/               SiteHeader (nav + menu mobile), SiteFooter, MarketingLayout
    site/                 Section, DemoLinks, InlineCode
    home/                 ProblemSection, SolutionSection, SuggestionSection,
                          DecisionsSection, LinksSection
    about/                ArchitectureSection, LimitationsSection
    ui/                   componentes shadcn
  screens/
    HomeScreen.tsx  AboutScreen.tsx  NotFoundScreen.tsx  DemoEntryScreen.tsx
    LoginScreen.tsx  LedgerScreen.tsx  TransactionForm.tsx
    AccountsPanel.tsx  StatementPanel.tsx  TransactionSummary.tsx
```

A lógica que merece teste está fora do JSX, em módulos puros: `routes`, `money`, `idempotency`,
`postFeedback`, `suggestion` e `transactionForm` têm testes unitários ao lado.

## Como o front fala com o backend

Em dev, `vite.config.ts` encaminha `/accounts` e `/transactions` para
`http://localhost:8080` (proxy do Vite), e o proxy remove o `WWW-Authenticate` do 401 —
com esse header o Chrome abriria o popup nativo e o `fetch` nunca entregaria o 401 ao app.
Em produção, `VITE_API_URL` aponta para a API pública (Render) e o backend precisa liberar
a origem do Pages em `LEDGERLENS_CORS_ALLOWED_ORIGINS` (§1 e §3 do contrato).

## Dependências de UI

Runtime: `tailwindcss` + `@tailwindcss/vite`, `@base-ui/react`,
`class-variance-authority`, `cn`, `lucide-react`, `tw-animate-css`, `shadcn`,
`@fontsource-variable/geist`. Componentes shadcn em `src/components/ui/`: alert, badge,
button, card, input, label, select, skeleton, table. `lucide-react` fica só com o ícone do menu
mobile e os seletores; não há mais componentes decorativos de animação.
