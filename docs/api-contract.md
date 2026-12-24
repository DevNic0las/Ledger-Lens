# Contrato da API — tela "Lançar transação"

Este documento é o **contrato vigente** entre o backend e o front para a tela de produto
**Lançar transação** (demo de ledger de dupla entrada). Ele foi escrito antes do código da
tela: o front pode ser implementado contra ele sem ler o código Java.

> **Escopo.** Cobre os endpoints que a tela usa: listar contas (com saldo), ler conta, ler
> saldo, listar transações, postar transação e sugerir conta, além da importação de extrato
> por imagem (`POST /imports`). `POST /accounts` é citado aqui só porque já existe e é usado
> pelo ambiente de desenvolvimento; o formato dele **não muda** neste contrato. Regra de
> unicidade de conta continua em aberto e não é tratada aqui.

Data do contrato: 07/12/2026. Base: branch `feat/transaction-entry-demo`.

---

## 1. Base URL e deploy

| Ambiente | URL base da API | Como o front obtém |
|---|---|---|
| desenvolvimento local | `http://localhost:8080` | proxy do Vite (basta não definir `VITE_API_URL`) |
| produção | URL pública do serviço no **Render**, por exemplo `https://ledgerlens-api.onrender.com` | variável de build `VITE_API_URL` no **Cloudflare Pages** |

O front (Cloudflare Pages) é um bundle estático: `VITE_API_URL` entra no build e **não** há
proxy. Toda chamada é cross-origin, então o backend precisa liberar a origem do Pages em
`LEDGERLENS_CORS_ALLOWED_ORIGINS` (ver §3).

O banco em produção é **Neon Postgres**; `SPRING_DATASOURCE_URL` precisa estar no formato JDBC
(`jdbc:postgresql://...`). Uma URL `postgresql://...` do painel do Neon **não** funciona:
o Hikari recusa com `'url' must start with "jdbc"`.

Variáveis obrigatórias no Render:

| Variável | Exemplo | Observação |
|---|---|---|
| `DEMO_USER` / `DEMO_PASSWORD` | `demo` / senha longa | **sem default**: sem elas a aplicação não sobe |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://.../neondb?sslmode=require` | precisa começar com `jdbc:` |
| `SPRING_DATASOURCE_USERNAME` / `_PASSWORD` | credenciais do Neon | — |
| `LEDGERLENS_CORS_ALLOWED_ORIGINS` | `https://ledgerlens.pages.dev` | origem **sem barra no final** |
| `RATE_LIMIT_SUGGEST_PER_MINUTE` | `30` | valor recomendado para a demo — ver §7 |

---

## 2. Autenticação

Toda rota exige **HTTP Basic** (`Authorization: Basic base64(usuario:senha)`), exceto:

- `OPTIONS` (preflight CORS);
- `/actuator/health`;
- `/swagger-ui/**` e `/v3/api-docs/**`;
- `POST /imports`, **somente** no modo demo (`LENS_DEMO_ENABLED=true` — propriedade
  `lens.demo.enabled` — ou perfil `demo`). Fora dele, `POST /imports` continua exigindo a
  credencial.

Existe **um único usuário em memória**, definido por `DEMO_USER`/`DEMO_PASSWORD`. Não há
cadastro, papéis, escopo por cliente nem revogação. O front guarda a credencial **só em
memória** da aba (recarregar volta ao login) — o contrato não usa cookie nem token.

Sem credencial (ou com credencial errada) a resposta é `401`:

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/problem+json

{
  "title": "Unauthorized",
  "status": 401,
  "detail": "Authentication is required to access this resource",
  "instance": "/accounts",
  "code": "UNAUTHORIZED",
  "message": "Authentication is required to access this resource"
}
```

**Não há header `WWW-Authenticate`.** É deliberado: com ele, o Chrome intercepta o `fetch` e o
app nunca recebe o `401`, o que tornaria login e sessão expirada inutilizáveis em JavaScript.
O front nunca deve depender de challenge nem de `Authenticator` do navegador.

---

## 3. CORS

Origens liberadas vêm de `LEDGERLENS_CORS_ALLOWED_ORIGINS` (lista separada por vírgula,
propriedade `ledgerlens.cors.allowed-origins`). **O padrão é vazio**: nenhuma origem é liberada
sem configuração explícita. Não existe `*`.

| Item | Valor |
|---|---|
| `Access-Control-Allow-Origin` | a origem exata da lista (sem barra no final) |
| `Access-Control-Allow-Methods` | `GET, POST, OPTIONS` |
| `Access-Control-Allow-Headers` | `Authorization`, `Content-Type`, `Idempotency-Key` |
| `Access-Control-Expose-Headers` | `Retry-After`, `X-RateLimit-Remaining` |
| `Access-Control-Max-Age` | `3600` |
| `Access-Control-Allow-Credentials` | desligado (Basic vai no header, não em cookie) |

**Preflight** (`OPTIONS`) responde **sem autenticação**: o navegador não envia `Authorization`
no `OPTIONS`, e exigir login ali impediria toda chamada real.

```http
OPTIONS /transactions
Origin: https://ledgerlens.pages.dev
Access-Control-Request-Method: POST
Access-Control-Request-Headers: Authorization, Content-Type, Idempotency-Key
```

```http
HTTP/1.1 200
Access-Control-Allow-Origin: https://ledgerlens.pages.dev
Access-Control-Allow-Methods: GET,POST,OPTIONS
Access-Control-Allow-Headers: Authorization, Content-Type, Idempotency-Key
Access-Control-Expose-Headers: Retry-After, X-RateLimit-Remaining
Access-Control-Max-Age: 3600
```

Origem fora da lista: o preflight devolve `403` **sem** `Access-Control-Allow-Origin` (o
navegador bloqueia a chamada). Preflight **não consome cota** de rate limit.

O `401` e o `429` de origem liberada **também** carregam `Access-Control-Allow-Origin`: sem
isso o navegador transforma o erro real em "erro de rede" e o app não consegue mostrar a
mensagem.

---

## 4. Convenções

- **JSON** com `Content-Type: application/json` no request; respostas de sucesso em
  `application/json`.
- **Dinheiro em centavos**: todo valor monetário é `long` no campo `*Cents` (`10000` = R$ 100,00).
  Não existe `double` para valor monetário no contrato.
- **Datas** em ISO-8601 UTC com `Z` (`occurredAt`), como `"2026-12-07T23:53:37.792401Z"`.
- **Ids** são UUID em string.
- **Erros** sempre em `application/problem+json` (RFC 9457) — ver §5.
- A ordem dos lançamentos (`entries`) não é significativa. O front pode exibi-los na ordem
  recebida.

---

## 5. Formato de erro

Todo erro de negócio tem o formato RFC 9457 **mais dois campos estáveis**:

| Campo | Tipo | Para que serve |
|---|---|---|
| `type` | string | URI do tipo do problema. **Hoje não é enviado** — pela RFC 9457 a ausência equivale a `"about:blank"`. Não conte com ele |
| `title` | string | resumo legível, específico do endpoint |
| `status` | int | o mesmo status HTTP |
| `detail` | string | explicação legível (compatibilidade RFC 9457) |
| `instance` | string | caminho da requisição |
| **`code`** | string | **código estável de máquina — o front mapeia por ele, nunca por texto** |
| **`message`** | string | mensagem legível humana; hoje espelha `detail` |

Campos extras por caso: `missingAccountIds` (contas inexistentes numa transação),
`retryAfterSeconds` (429) e `errors` (lista de violações de validação de corpo).

```json
{
  "title": "Business rule violated",
  "status": 422,
  "detail": "Transaction is unbalanced",
  "instance": "/transactions",
  "code": "TRANSACTION_UNBALANCED",
  "message": "Transaction is unbalanced"
}
```

### 5.1 Tabela de `code`

| `code` | Status | Quando ocorre |
|---|---|---|
| `UNAUTHORIZED` | 401 | credencial ausente ou inválida |
| `FORBIDDEN` | 403 | acesso negado (hoje não ocorre em uso normal) |
| `ACCOUNT_NOT_FOUND` | 404 | `GET /accounts/{id}`, `.../balance` ou `GET /transactions?accountId=` com id inexistente |
| `ACCOUNT_ALREADY_EXISTS` | 409 | `POST /accounts` com `(name, currency)` já existente (endpoint legado, fora da tela) |
| `IDEMPOTENCY_KEY_CONFLICT` | 409 | `POST /transactions` com a mesma `Idempotency-Key` e conteúdo diferente |
| `TRANSACTION_TOO_FEW_ENTRIES` | 422 | transação com menos de 2 lançamentos |
| `TRANSACTION_UNBALANCED` | 422 | soma dos débitos ≠ soma dos créditos |
| `TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE` | 422 | algum lançamento com `amountCents <= 0` |
| `TRANSACTION_ACCOUNT_NOT_FOUND` | 422 | conta citada na transação não existe (inclui `missingAccountIds`) |
| `SUGGESTION_PROVIDER_UNAVAILABLE` | 502 | o provedor de sugestão falhou (timeout, erro, resposta inválida) |
| `ARQUIVO_VAZIO` | 400 | `POST /imports` com arquivo vazio |
| `ARQUIVO_MUITO_GRANDE` | 413 | `POST /imports` com arquivo acima de 5 MB |
| `FORMATO_NAO_SUPORTADO` | 415 | `POST /imports` com arquivo cujo tipo não tem extrator |
| `EXTRACAO_INVALIDA` | 422 | linha ou resposta do modelo de visão fora do contrato — ver §6.7 |
| `LIMITE_DE_USO` | 429 | limite de uso da importação ou do provedor de visão — ver §6.7 e §7 |
| `PROVEDOR_INDISPONIVEL` | 502 | erro HTTP ou de rede do provedor de visão — ver §6.7 |
| `TEMPO_LIMITE_EXCEDIDO` | 504 | timeout do provedor de visão — ver §6.7 |
| `INVALID_REQUEST_BODY` | 400 | corpo interpretável mas inválido: campo obrigatório ausente, texto em branco, lista vazia, valor fora do formato |
| `MALFORMED_REQUEST_BODY` | 400 | JSON malformado ou valor que não converte para o tipo do campo |
| `MISSING_HEADER` | 400 | header obrigatório ausente (`Idempotency-Key`) |
| `INVALID_PARAMETER` | 400 | parâmetro de query/path não converte (ex.: `accountId` que não é UUID) |
| `INVALID_CURSOR` | 400 | `cursor` de `GET /transactions` ilegível |
| `INVALID_PAGINATION` | 400 | `page`/`size` de `GET /accounts` ou `limit` de `GET /transactions` fora da faixa |
| `RATE_LIMITED` | 429 | cota do rate limit estourada — ver §7 |

### 5.2 Erros sem `code`

Alguns erros **não** são gerados pelos nossos handlers e não têm `code`:

| Status | Origem | Corpo |
|---|---|---|
| `404` | rota inexistente | `problem+json` com `detail: "No static resource ..."` |
| `405` | método não suportado na rota | `problem+json` |
| `415` | `Content-Type` da requisição não suportado (fora do arquivo de `POST /imports`, que tem `code` próprio) | `problem+json` |
| `406` | `Accept` inaceitável | `problem+json` |
| `500` | erro inesperado (bug) | formato **legado** `{timestamp, status, error, path}`, em `application/json`, **sem** detalhe interno |

Regra prática para o front: **se houver `code`, decida por ele; se não houver, decida pelo
`status`.** O `500` nunca traz stack trace, nome de classe nem mensagem interna.

---

## 6. Endpoints

### 6.1 `GET /accounts` — listar contas com saldo

Lista paginada por `OFFSET`, ordenada por `name`, depois `currency`. **Cada item traz o saldo
derivado** em `balanceCents` — uma query agregada por página, nunca N+1; o saldo **não** é
armazenado em coluna.

| Item | Valor |
|---|---|
| Método / path | `GET /accounts` |
| Query params | `page` (int, 0-based, default `0`, mínimo `0`) e `size` (int, default `50`, faixa `1..200`) |
| Headers | `Authorization` |
| Body | — |

**200** — sempre que o pedido é válido, inclusive quando não há conta nenhuma:

```json
{
  "items": [
    {
      "id": "a5296991-c5f0-4f92-9b80-89949a038457",
      "name": "Conta Corrente",
      "currency": "BRL",
      "type": "ASSET",
      "balanceCents": 10000
    },
    {
      "id": "a81b2fb1-2434-4afe-ae6b-fbd531608489",
      "name": "Alimentação",
      "currency": "BRL",
      "type": "EXPENSE",
      "balanceCents": 0
    }
  ],
  "page": 0,
  "size": 50,
  "total": 2
}
```

Regras do `balanceCents`:

- é `long`, em centavos; pode ser **negativo** (saldo invertido em relação ao lado normal);
- conta **existente sem lançamento** ⇒ `0` (não é omitido);
- segue o lado normal do `type`: `ASSET`/`EXPENSE` somam débito; `LIABILITY`/`EQUITY`/`REVENUE`
  somam crédito;
- listar **não** muda nenhuma regra de saldo: é o mesmo cálculo de `GET /accounts/{id}/balance`.

**400** — `page`/`size` fora da faixa:

```json
{
  "title": "Invalid pagination",
  "status": 400,
  "detail": "size must be between 1 and 200, got 0",
  "instance": "/accounts",
  "code": "INVALID_PAGINATION",
  "message": "size must be between 1 and 200, got 0"
}
```

Lista vazia é `200` com `{"items":[],"page":0,"size":50,"total":0}` — **não** é `404`.

> `balanceCents` existe **apenas** no item de `GET /accounts`. `GET /accounts/{id}` e a
> resposta de `POST /accounts` mantêm o formato antigo (sem saldo); para saldo de uma conta
> use `GET /accounts/{id}/balance`.

---

### 6.2 `GET /accounts/{id}` — ler conta

| Item | Valor |
|---|---|
| Método / path | `GET /accounts/{id}` |
| Path param | `id` (UUID) |
| Headers | `Authorization` |

**200**:

```json
{
  "id": "a5296991-c5f0-4f92-9b80-89949a038457",
  "name": "Conta Corrente",
  "currency": "BRL",
  "type": "ASSET"
}
```

**404** — conta inexistente:

```json
{
  "title": "Account not found",
  "status": 404,
  "detail": "Account not found: 99999999-9999-9999-9999-999999999999",
  "instance": "/accounts/99999999-9999-9999-9999-999999999999",
  "code": "ACCOUNT_NOT_FOUND",
  "message": "Account not found: 99999999-9999-9999-9999-999999999999"
}
```

**400** — `id` que não é UUID (`code: "INVALID_PARAMETER"`).

---

### 6.3 `GET /accounts/{id}/balance` — saldo derivado

| Item | Valor |
|---|---|
| Método / path | `GET /accounts/{id}/balance` |
| Path param | `id` (UUID) |
| Headers | `Authorization` |

**200** — o saldo pode ser negativo e nunca é armazenado:

```json
{"accountId":"a5296991-c5f0-4f92-9b80-89949a038457","balanceCents":10000}
```

**404** — conta inexistente (`code: "ACCOUNT_NOT_FOUND"`).
**400** — `id` que não é UUID (`code: "INVALID_PARAMETER"`).

---

### 6.4 `GET /transactions` — extrato

Extrato paginado por **keyset**: o cliente recebe `nextCursor` e devolve em `cursor`. A
ordenação é `occurred_at DESC, id DESC` (mais recentes primeiro). **Não há `total`** — o fim é
sinalizado pela **ausência de `nextCursor`**.

| Item | Valor |
|---|---|
| Método / path | `GET /transactions` |
| Query params | `limit` (int, default `25`, faixa `1..100`), `cursor` (token opaco), `accountId` (UUID, opcional) |
| Headers | `Authorization` |

**200**:

```json
{
  "items": [
    {
      "id": "559bf060-7417-4248-9efb-f453b55b5979",
      "occurredAt": "2026-12-07T23:53:37.792401Z",
      "description": "Pix contrato",
      "entries": [
        {
          "id": "aed10bb2-930b-4d01-99df-fecb79d04397",
          "accountId": "a5296991-c5f0-4f92-9b80-89949a038457",
          "direction": "DEBIT",
          "amountCents": 10000
        },
        {
          "id": "fb608751-57a4-4f00-9f9f-42799a4cc5ef",
          "accountId": "d314211b-88af-4ffd-98d7-68349976cfc8",
          "direction": "CREDIT",
          "amountCents": 10000
        }
      ]
    }
  ],
  "nextCursor": "MjAyNi0xMi0wNVQyMzoxMToxNy4zNzgyNjJafDIxYmUwOWMxLTU1ZmItNDA2OC04ZDlkLWVmYWNkNWRiMTgzOQ"
}
```

- `nextCursor` **presente** ⇒ há próxima página; **ausente** ⇒ acabou (o campo é omitido do
  JSON, não vem `null`).
- O token é **opaco**: o front só devolve o que recebeu. Não monte cursor a partir de
  `occurredAt`/`id`.
- `?accountId=` filtra o extrato de **uma conta**. A transação aparece **uma vez**, com todos
  os lançamentos (inclusive os das outras contas da mesma transação).
- Conta existente sem lançamento ⇒ `200` com `items: []`. Conta inexistente ⇒ `404`.
- `occurredAt` é o instante do servidor; o front não o envia.

**400** — `limit` fora da faixa (`code: "INVALID_PAGINATION"`) ou `cursor` ilegível
(`code: "INVALID_CURSOR"`):

```json
{
  "title": "Invalid cursor",
  "status": 400,
  "detail": "Cursor is not a valid pagination token",
  "instance": "/transactions",
  "code": "INVALID_CURSOR",
  "message": "Cursor is not a valid pagination token"
}
```

**404** — `accountId` inexistente (`code: "ACCOUNT_NOT_FOUND"`).

---

### 6.5 `POST /transactions` — lançar transação (dupla entrada)

Endpoint da tela. Grava a transação e todos os lançamentos atomicamente. O **frontend gera a
`Idempotency-Key`** (ex.: `crypto.randomUUID()`), uma por **tentativa lógica de lançamento**, e
a reutiliza em retries.

| Item | Valor |
|---|---|
| Método / path | `POST /transactions` |
| Headers | `Authorization`, `Content-Type: application/json`, **`Idempotency-Key`** (obrigatório) |
| Body | `description` (string, não em branco), `entries` (lista, no mínimo 1 item enviado; a regra contábil exige 2) |

**Request**:

```json
{
  "description": "Pix para mercado",
  "entries": [
    {"accountId": "a5296991-c5f0-4f92-9b80-89949a038457", "direction": "DEBIT",  "amountCents": 10000},
    {"accountId": "d314211b-88af-4ffd-98d7-68349976cfc8", "direction": "CREDIT", "amountCents": 10000}
  ]
}
```

- `direction`: `"DEBIT"` ou `"CREDIT"`.
- `amountCents`: inteiro `> 0` (`long`), em centavos.
- `id` da transação, `id` de cada lançamento e `occurredAt` são gerados pelo **servidor** e
  devem ser omitidos no request.

**201 Created** — gravado agora. Corpo é a transação com os ids gerados:

```json
{
  "id": "559bf060-7417-4248-9efb-f453b55b5979",
  "occurredAt": "2026-12-07T23:53:37.792401Z",
  "description": "Pix para mercado",
  "entries": [
    {"id": "aed10bb2-930b-4d01-99df-fecb79d04397", "accountId": "a5296991-c5f0-4f92-9b80-89949a038457", "direction": "DEBIT",  "amountCents": 10000},
    {"id": "fb608751-57a4-4f00-9f9f-42799a4cc5ef", "accountId": "d314211b-88af-4ffd-98d7-68349976cfc8", "direction": "CREDIT", "amountCents": 10000}
  ]
}
```

**200 OK** — a mesma `Idempotency-Key` já foi gravada com **conteúdo idêntico**. O corpo é a
transação **original** (com os ids originais, não os que o request enviaria). O front deve
tratar `200` como sucesso e usar o `id` devolvido.

```json
{
  "id": "559bf060-7417-4248-9efb-f453b55b5979",
  "occurredAt": "2026-12-07T23:53:37.792401Z",
  "description": "Pix para mercado",
  "entries": [ "..." ]
}
```

**409 Conflict** — mesma chave, **conteúdo diferente** (descrição ou multiconjunto de
lançamentos). Não devolve a original em silêncio: o front deve gerar uma chave nova se quiser
lançar outro pedido.

```json
{
  "title": "Idempotency key conflict",
  "status": 409,
  "detail": "Idempotency key reused with different content: 3f8c2a1e-...",
  "instance": "/transactions",
  "code": "IDEMPOTENCY_KEY_CONFLICT",
  "message": "Idempotency key reused with different content: 3f8c2a1e-..."
}
```

**422 Unprocessable Entity** — pedido interpretável que viola regra de negócio. Quatro `code`
possíveis:

```json
{
  "title": "Business rule violated",
  "status": 422,
  "detail": "Transaction is unbalanced",
  "instance": "/transactions",
  "code": "TRANSACTION_UNBALANCED",
  "message": "Transaction is unbalanced"
}
```

```json
{
  "title": "Business rule violated",
  "status": 422,
  "detail": "Transaction must have at least two entries",
  "instance": "/transactions",
  "code": "TRANSACTION_TOO_FEW_ENTRIES",
  "message": "Transaction must have at least two entries"
}
```

```json
{
  "title": "Business rule violated",
  "status": 422,
  "detail": "Amount must be positive",
  "instance": "/transactions",
  "code": "TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE",
  "message": "Amount must be positive"
}
```

```json
{
  "title": "Accounts not found",
  "status": 422,
  "detail": "Some accounts referenced by the transaction do not exist",
  "instance": "/transactions",
  "code": "TRANSACTION_ACCOUNT_NOT_FOUND",
  "message": "Some accounts referenced by the transaction do not exist",
  "missingAccountIds": ["99999999-9999-9999-9999-999999999999"]
}
```

**400 Bad Request** — pedido não interpretável:

- sem header `Idempotency-Key` ⇒ `code: "MISSING_HEADER"`;
- JSON malformado / `direction` desconhecida ⇒ `code: "MALFORMED_REQUEST_BODY"`;
- `description` ausente/em branco ou `entries` vazio/ausente ⇒ `code: "INVALID_REQUEST_BODY"`
  (campos inválidos ainda trazem `errors`).

```json
{
  "title": "Missing required header",
  "status": 400,
  "detail": "Required header is missing: Idempotency-Key",
  "instance": "/transactions",
  "code": "MISSING_HEADER",
  "message": "Required header is missing: Idempotency-Key"
}
```

Para corpo interpretável mas inválido (`INVALID_REQUEST_BODY`), o corpo traz também
`errors`, com uma entrada por campo violado:

```json
{
  "title": "Invalid request body",
  "status": 400,
  "detail": "One or more fields are missing or invalid",
  "instance": "/transactions",
  "code": "INVALID_REQUEST_BODY",
  "message": "One or more fields are missing or invalid",
  "errors": ["entries: must not be empty"]
}
```

JSON malformado e tipo de campo inválido respondem `MALFORMED_REQUEST_BODY`; parâmetro de
query/path que não converte (ex.: `accountId` que não é UUID) responde `INVALID_PARAMETER`.

#### Semântica da idempotência (importante para a tela)

- A identidade é `Idempotency-Key` + `description` (byte a byte, **sem** `trim`) + o
  **multiconjunto** de `(accountId, direction, amountCents)`. `occurredAt` e ids ficam de fora.
- Chave nova ⇒ `201`. Mesma chave + mesmo conteúdo ⇒ `200` com a original. Mesma chave +
  conteúdo diferente ⇒ `409`.
- A chave é **global** (sem escopo por usuário/conta) e não tem limite de tamanho. Use UUID.
- Retry de rede/timeout deve repetir **exatamente** o mesmo corpo e a mesma chave.

#### Persistência da chave no cliente (front)

O backend não muda: quem guarda a chave é a aba do navegador. A tentativa pendente é
`{ key, contentHash }` em `sessionStorage` (chave `ledgerlens.pending-idempotency-attempt`),
onde `contentHash` é o FNV-1a de 64 bits da identidade canônica acima (`description` +
multiconjunto ordenado das linhas). As regras:

| Evento | Chave pendente |
|---|---|
| Abrir o formulário | se existe pendente, é **adotada**; o hash salvo diz se o próximo envio reusa ou renova |
| Enviar com o **mesmo** conteúdo do hash salvo | **reusa** a mesma chave (é o que garante o `200` do backend) |
| Enviar com conteúdo **diferente** do hash salvo | **renova** a chave e regrava o novo hash |
| `201`, `200` ou `409` | **apaga** (a tentativa lógica terminou; a próxima usa chave nova) |
| Rede, timeout, `5xx` | **mantém** — é exatamente o caso que a persistência protege |
| `422` | **mantém** — o retry com o mesmo conteúdo continua com a mesma chave; editar o conteúdo muda o hash e renova |
| `429`, `400`, `401` | mantém (a tentativa não foi concluída; a chave pode ser reenviada) |

Todo acesso ao `sessionStorage` é `try/catch` e opcional: em modo privado, com a cota cheia ou
com o storage bloqueado, o app segue funcionando **sem persistência** (a chave vive só em
memória). Limite que permanece: fechar a aba (ou um `sessionStorage` indisponível) antes da
resposta perde a chave; o retry depois disso pode duplicar o lançamento — o backend não oferece
consulta por conteúdo.

---

### 6.6 `POST /transactions/suggest-account` — sugerir conta

Consulta (não grava nada): sugere a conta provável para uma descrição. A tela usa para
pré-selecionar a conta de contrapartida; o usuário sempre pode trocar.

| Item | Valor |
|---|---|
| Método / path | `POST /transactions/suggest-account` |
| Headers | `Authorization`, `Content-Type: application/json` |
| Body | `{"description": "..."}` — não em branco, no máximo **200** caracteres |

**200** — com sugestão acima do limiar de confiança (`0.5`):

```json
{"accountId":"6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c","confidence":0.97}
```

**200** — sem sugestão: `accountId` é **omitido** do JSON e `confidence` aparece sempre:

```json
{"confidence":0.0}
```

`0.0` significa "não reconheci nada"; um valor abaixo do limiar (ex.: `0.4`) significa
"reconheci de longe, mas não aponto conta". O `accountId`, quando presente, é **sempre** de uma
conta que existe.

**400** — descrição ausente, em branco ou com mais de 200 caracteres (`code`:
`INVALID_REQUEST_BODY`); JSON malformado (`MALFORMED_REQUEST_BODY`).

**502** — o provedor de sugestão falhou (timeout, erro HTTP, resposta inválida). `500`
continua significando bug nosso; a distinção importa porque a ação do front é diferente:
mostrar "sugestão indisponível" e deixar o usuário escolher a conta à mão.

```json
{
  "title": "Suggestion provider failed",
  "status": 502,
  "detail": "The account suggestion provider is currently unavailable",
  "instance": "/transactions/suggest-account",
  "code": "SUGGESTION_PROVIDER_UNAVAILABLE",
  "message": "The account suggestion provider is currently unavailable"
}
```

**429** — cota de sugestão estourada — ver §7.

---

### 6.7 `POST /imports` — importar extrato por imagem

Lê um extrato de imagem (captura de tela) e devolve as linhas extraídas e os avisos de
conferência de saldo. A importação é **stateless**: nada do arquivo nem das linhas é gravado
em banco ou em disco.

| Item | Valor |
|---|---|
| Método / path | `POST /imports` |
| Headers | `Authorization` (exceto no modo demo), `Content-Type: multipart/form-data; boundary=...` |
| Multipart `file` | obrigatório; `image/png`, `image/jpeg` ou `image/webp`; até **5 MB** |
| Multipart `saldoInicial` / `saldoFinal` | parâmetros opcionais (campo multipart ou query), decimais com ponto; usados quando alguma linha não tem saldo |

O extrator é escolhido pelo `Content-Type` do arquivo via `support()`. No modo demo
(`LENS_DEMO_ENABLED=true` ou perfil `demo`) este `POST` é público; fora dele segue o HTTP Basic
de §2. O rate limit próprio de `/imports` vale **sempre**, independentemente do modo demo (ver
§7).

**200 OK** — linhas extraídas na ordem do extrato e avisos de saldo:

```json
{
  "lines": [
    {
      "date": "2026-02-01",
      "description": "Pix recebido",
      "amount": 100.50,
      "type": "INCOME",
      "balance": 1100.50
    },
    {
      "date": "2026-02-02",
      "description": "Compra",
      "amount": 50.00,
      "type": "EXPENSE",
      "balance": 1000.00
    }
  ],
  "warnings": [
    {"index": 1, "message": "Balance does not match previous transactions"}
  ]
}
```

- `date` é ISO (`yyyy-MM-dd`); `amount` e `balance` são decimais JSON; `type` é `INCOME` ou
  `EXPENSE`; `balance` pode ser `null` quando o print não mostra o saldo da linha.
- `warnings[].index` é base zero. Quando todas as linhas têm saldo, a conferência compara
  o saldo anterior ± `amount` com o `balance` de cada linha. Quando falta saldo em alguma
  linha, ela compara `saldoInicial` (zero se omitido) + soma das movimentações com
  `saldoFinal`, e uma divergência aponta todos os índices. **Aviso não é erro:** a resposta
  continua `200`, com a lista de avisos possivelmente vazia.

**400** — arquivo vazio (`code: "ARQUIVO_VAZIO"`).

**401** — fora do modo demo, sem credencial (`UNAUTHORIZED`). No modo demo, este `POST` não
exige login.

**413** — arquivo acima de **5 MB** (`code: "ARQUIVO_MUITO_GRANDE"`); o limite também é
aplicado no multipart do servidor (`spring.servlet.multipart.max-file-size` /
`max-request-size`).

**415** — nenhum extrator suporta o `Content-Type` do arquivo (`code:
"FORMATO_NAO_SUPORTADO"`).

**422** — o modelo devolveu linha ou resposta fora do contrato (data inválida, valor não
positivo, tipo inválido, descrição vazia, JSON inválido) — `code: "EXTRACAO_INVALIDA"`. A
mensagem aponta o índice da linha e não carrega valor, descrição nem outro dado financeiro:

```json
{
  "title": "Invalid extraction",
  "status": 422,
  "detail": "Line 1: invalid amount",
  "instance": "/imports",
  "code": "EXTRACAO_INVALIDA",
  "message": "Line 1: invalid amount"
}
```

**429** — limite de uso atingido, seja a cota local de `/imports` (por IP ou o teto diário
global de §7), seja o provedor de visão respondendo `429` — `code: "LIMITE_DE_USO"`. A resposta
traz o header `Retry-After` (segundos) e o campo `retryAfterSeconds` no corpo; espere esse
tempo antes de tentar de novo.

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 30
```

```json
{
  "title": "Too Many Requests",
  "status": 429,
  "detail": "Usage limit reached. Retry after 30 seconds.",
  "instance": "/imports",
  "code": "LIMITE_DE_USO",
  "message": "Usage limit reached. Retry after 30 seconds.",
  "retryAfterSeconds": 30
}
```

**502** — o provedor de visão falhou (HTTP de erro, inclusive 5xx, ou falha de rede) — `code:
"PROVEDOR_INDISPONIVEL"`. O corpo não expõe resposta, URL nem causa interna do provedor.

**504** — o provedor de visão estourou o tempo limite — `code: "TEMPO_LIMITE_EXCEDIDO"`.

Todos os erros seguem o formato de §5 (`application/problem+json` com `code` e `message`).

---

## 7. Rate limit

Aplicado **por IP, antes da autenticação** (tentar senha errada também paga cota), em memória.
Três categorias com baldes **independentes**:

| Categoria | Cota **padrão versionada** | Escopo |
|---|---|---|
| `POST /transactions/suggest-account` | **5 / min** | por IP |
| `POST /imports` | **5 / 10 min** + teto global de **200 / dia** | por IP e global (uma instância) |
| demais endpoints (`/accounts`, `/transactions`, ...) | **60 / min** | por IP |
| `OPTIONS` (preflight) | **sem cota** | — |
| `/actuator/health` | **sem cota** | — |

O rate limit de `/imports` vale sempre que o filtro de rate limit estiver habilitado (o padrão),
não só no modo demo, e é configurável pelas propriedades
`ledgerlens.rate-limit.imports-per-window`, `imports-window` e `imports-global-daily`
(variáveis `RATE_LIMIT_IMPORTS_PER_WINDOW`, `RATE_LIMIT_IMPORTS_WINDOW` e
`RATE_LIMIT_IMPORTS_GLOBAL_DAILY`).

O default **não muda** no código. Para a demo, configure no ambiente do Render:

```text
RATE_LIMIT_SUGGEST_PER_MINUTE=30
RATE_LIMIT_IMPORTS_PER_WINDOW=5
RATE_LIMIT_IMPORTS_WINDOW=10m
RATE_LIMIT_IMPORTS_GLOBAL_DAILY=200
```

Valor recomendado **30**: a tela chama a sugestão no máximo uma vez por descrição (com
debounce ~400 ms no front) e a sessão de demo dura poucos minutos; 5/min apertaria a taxa de
sucesso de uma demonstração ao vivo (incluindo retries), e 30 continua protegendo o provedor
de um laço acidental. A cota geral de 60/min cobre com folga a sequência normal da tela
(1 sugestão + ~10 listagens + 2 postagens).

Toda resposta aceita traz `X-RateLimit-Remaining` (requisições restantes no balde). Ao estourar:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 12
```

```json
{
  "title": "Too Many Requests",
  "status": 429,
  "detail": "Too many requests for this endpoint. Retry after 12 seconds.",
  "code": "RATE_LIMITED",
  "message": "Too many requests for this endpoint. Retry after 12 seconds.",
  "retryAfterSeconds": 12
}
```

Verificado contra o servidor real com `RATE_LIMIT_SUGGEST_PER_MINUTE=30`: a 32ª sugestão do
mesmo IP no mesmo minuto veio `429` com `code: "RATE_LIMITED"`, `Retry-After: 1` e
`retryAfterSeconds: 1`.

No `POST /imports`, o mesmo `429` usa `code: "LIMITE_DE_USO"` (tanto na cota local quanto no
`429` devolvido pelo provedor de visão), mantendo o formato `problem+json`, o header
`Retry-After` e o campo `retryAfterSeconds` — ver §6.7.

O front deve ler `code === "RATE_LIMITED"` (em `/imports`, `code === "LIMITE_DE_USO"`), esperar
`Retry-After` (header exposto pelo CORS) ou `retryAfterSeconds` e mostrar a mensagem; **nunca**
repetir em laço. A sugestão é a única chamada que a tela dispara por tecla: aplique debounce
(~400 ms) para não consumir uma chamada por caractere digitado.

> **Limitação (em memória, por instância):** os baldes por IP e o contador diário global vivem
> no processo. Com N instâncias atrás de um load balancer, a cota efetiva por IP e o teto
> diário global são multiplicados por N; um restart também zera os contadores. O Render da
> demo roda uma instância. Para várias instâncias seria necessário um armazenamento
> compartilhado; sticky session não resolve o teto global.

---

## 8. Resumo dos status por endpoint

| Endpoint | Status possíveis |
|---|---|
| `GET /accounts` | `200`, `400` (`INVALID_PAGINATION`), `401` |
| `GET /accounts/{id}` | `200`, `400` (`INVALID_PARAMETER`), `401`, `404` (`ACCOUNT_NOT_FOUND`) |
| `GET /accounts/{id}/balance` | `200`, `400` (`INVALID_PARAMETER`), `401`, `404` (`ACCOUNT_NOT_FOUND`) |
| `GET /transactions` | `200`, `400` (`INVALID_PAGINATION`, `INVALID_CURSOR`), `401`, `404` (`ACCOUNT_NOT_FOUND`), `429` |
| `POST /transactions` | `201`, `200`, `400` (`MISSING_HEADER`, `MALFORMED_REQUEST_BODY`, `INVALID_REQUEST_BODY`), `401`, `409` (`IDEMPOTENCY_KEY_CONFLICT`), `422` (`TRANSACTION_*`), `429` |
| `POST /transactions/suggest-account` | `200`, `400` (`INVALID_REQUEST_BODY`, `MALFORMED_REQUEST_BODY`), `401`, `429` (`RATE_LIMITED`), `502` (`SUGGESTION_PROVIDER_UNAVAILABLE`) |
| `POST /imports` | `200`, `400` (`ARQUIVO_VAZIO`), `401` (fora do modo demo), `413` (`ARQUIVO_MUITO_GRANDE`), `415` (`FORMATO_NAO_SUPORTADO`), `422` (`EXTRACAO_INVALIDA`), `429` (`LIMITE_DE_USO`), `502` (`PROVEDOR_INDISPONIVEL`), `504` (`TEMPO_LIMITE_EXCEDIDO`) |
| `OPTIONS /**` | `200` com headers CORS, **sem auth e sem cota** |

---

## 9. Observações de deploy

1. **Render (API):** definir `DEMO_USER`, `DEMO_PASSWORD`, `SPRING_DATASOURCE_URL` (JDBC),
   `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`,
   `LEDGERLENS_CORS_ALLOWED_ORIGINS=https://<projeto>.pages.dev` e
   `RATE_LIMIT_SUGGEST_PER_MINUTE=30`. O Flyway aplica as migrations no boot. Para a
   importação funcionar: `LEDGERLENS_SUGGESTER_BASE_URL`, `LEDGERLENS_SUGGESTER_API_KEY`,
   `LEDGERLENS_SUGGESTER_MODEL` e `LEDGERLENS_SUGGESTER_PATH` (provedor de visão — o mesmo
   path da sugestão de conta; ex.: `/api/v3/chat/completions` na Hive); para liberá-la sem login na demo:
   `LENS_DEMO_ENABLED=true` (ou perfil `demo`). As cotas de `/imports` podem ser ajustadas
   por `RATE_LIMIT_IMPORTS_PER_WINDOW`, `RATE_LIMIT_IMPORTS_WINDOW` e
   `RATE_LIMIT_IMPORTS_GLOBAL_DAILY`.
2. **Neon (banco):** usar a URL **JDBC** (`jdbc:postgresql://...?sslmode=require`), não a URI
   `postgresql://` do painel.
3. **Cloudflare Pages (front):** definir `VITE_API_URL=https://<serviço>.onrender.com` no build
   do Pages (variável de build, não de runtime). Sem barra no final.
4. **CORS:** a origem do Pages precisa estar em `LEDGERLENS_CORS_ALLOWED_ORIGINS`, **sem barra
   no final**. Origem com barra não casa e todo preflight falha.
5. **Proxy do Render:** o backend já usa `server.forward-headers-strategy: framework`, então o
   rate limit enxerga o IP do cliente (via `X-Forwarded-For` do proxy), não o do proxy.
6. **Cold start:** uma instância gratuita do Render hiberna; a primeira chamada pode demorar e
   o front deve mostrar loading em vez de tratar como falha.

---

## 10. O que este contrato NÃO muda

- `POST /accounts` continua com o mesmo request/response (sem `balanceCents`). A regra de
  unicidade `(name, currency)` segue em aberto e não é escopo desta tela.
- As regras contábeis não mudaram: mínimo de 2 lançamentos, débitos = créditos, valor `> 0`,
  conta existente. O que mudou foi só o **diagnóstico** mais preciso (dois `code` distintos no
  lugar de um genérico).
- Nenhum saldo é armazenado: `balanceCents` é sempre derivado dos lançamentos.
- `POST /imports` é stateless e não altera o ledger: o arquivo e as linhas extraídas não são
  gravados em banco nem em disco.
