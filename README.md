# Ledger Lens

[![CI](https://github.com/DevNic0las/Ledger-Lens/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/DevNic0las/Ledger-Lens/actions/workflows/ci.yml)

## 1. O que é o projeto

Ledger Lens é um núcleo de **ledger de dupla entrada** (double-entry) em Java 25 + Spring Boot.
O objetivo é registrar transações financeiras em que cada movimento tem débitos e créditos que
se anulam, e responder "qual é o saldo desta conta?" **derivando** a resposta dos lançamentos,
nunca lendo um saldo armazenado.

Isso importa em contexto fintech porque saldo guardado é saldo que pode divergir: se ele é
calculado a partir de lançamentos imutáveis, qualquer inconsistência vira um erro detectável
na soma, e não um número silenciosamente errado em uma coluna.

> **Estado:** etapas 1 a 5 concluídas — domínio, persistência JDBC, saldo em SQL, idempotência
> concorrente no banco, **API REST** com criação/leitura de conta e postagem de transação — e o
> módulo de IA **funcional com provedor real** (porta, fake por palavras-chave, adaptador *chat
> completions* e corte de candidatas). O detalhe por etapa está na seção 5 e no histórico de
> [`docs/STATUS.md`](docs/STATUS.md).

## 2. Princípios de design

1. **Saldo é calculado, nunca guardado.** `LedgerRepository.balanceOf(accountId)` deriva o saldo
   dos lançamentos em uma única query SQL, respeitando o lado normal do tipo de conta
   (`ASSET`/`EXPENSE` → débito; `LIABILITY`/`EQUITY`/`REVENUE` → crédito). Não existe coluna de
   saldo no schema.
2. **Lançamentos são imutáveis no modelo.** `Transaction` e `Entry` são `record`, e
   `Transaction` faz `List.copyOf(entries)`. Postar não altera nem apaga lançamento anterior.
   O banco **não** impede `UPDATE`/`DELETE` — ver limitações na seção 6.
3. **Toda transação fecha.** O construtor de `Transaction` rejeita a transação se
   `soma(débitos) != soma(créditos)`, e exige mínimo de 2 lançamentos.
4. **Idempotência decidida pela constraint.** `transaction.idempotency_key` é `UNIQUE` e o
   `INSERT` usa `ON CONFLICT (idempotency_key) DO NOTHING`. Chave nova → `POSTED`; mesma chave
   com mesmo conteúdo → `DUPLICATE`; mesma chave com conteúdo diferente →
   `IdempotencyConflictException`. Não existe consulta prévia (`exists` + `save`).
5. **Dinheiro em `long` de centavos.** `Entry.amountCents` é `long` e precisa ser `> 0`.
   Nunca `double`/`float`. No banco, `amount_cents BIGINT` com `CHECK (amount_cents > 0)`.
6. **Uma transação de banco por escrita.** `save()` grava o cabeçalho e todos os lançamentos
   dentro do mesmo `TransactionTemplate`: ou tudo entra, ou nada entra.

## 3. Como rodar e testar

Pré-requisitos reais do que existe hoje:

- JDK 25 (o `pom.xml` fixa `java.version=25`).
- Docker rodando — os testes de integração sobem um Postgres 17 via Testcontainers.
- Não é preciso ter Maven instalado: use o wrapper (`./mvnw`).

### Do zero

O repositório tem `docker-compose.yml` na raiz, com **só o banco** (Postgres 17, volume
nomeado). A aplicação roda fora do compose, pelo `./mvnw`, para o código recarregar quente
enquanto você mexe nele.

```bash
# 1) banco no ar, esperando aceitar conexão (o healthcheck evita corrida com o Flyway)
docker compose up -d --wait

# 2) suba a aplicação; o Flyway aplica as migrations no boot.
# Fora dos perfis dev/test a credencial NUNCA tem default: o passo 2 falha sem ela.
DEMO_USER=demo DEMO_PASSWORD=demo ./mvnw spring-boot:run
```

> Alternativa para desenvolvimento: `SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run` usa
> `demo`/`demo` automaticamente. Em produção e no Render, defina `DEMO_USER` e `DEMO_PASSWORD`
> explicitamente — ver [Segurança da demo](#segurança-da-demo).

O compose publica em `localhost:5432`, que é o default do `application.yaml`. Banco, usuário e
senha são `ll`, `postgres` e `pw` nos dois — é um banco descartável de desenvolvimento.

Se você já tem um Postgres e não quer o compose, aponte para ele:

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://outro-host:5432/db \
SPRING_DATASOURCE_USERNAME=user \
SPRING_DATASOURCE_PASSWORD=secret \
./mvnw spring-boot:run
```

O passo a passo do ambiente de desenvolvimento — inclusive como aplicar o seed de contas — está
em [`docs/dev/README.md`](docs/dev/README.md). O seed **não** é migration: vive em `docs/dev/`
de propósito, para não rodar em produção nem nos testes.

A aplicação sobe em `http://localhost:8080`.

### Imagem Docker

O `Dockerfile` é multi-stage: compila com JDK 25 e roda num JRE 25 slim, como usuário não-root,
copiando só o jar. A imagem final fica em torno de **145 MB**.

```bash
docker build -t ledgerlens .
docker run -p 8080:8080 \
  -e DEMO_USER=demo -e DEMO_PASSWORD=demo \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://host:5432/ll \
  ledgerlens
```

`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70` já vem definido na imagem (container pequeno), a
porta vem de `PORT` (padrão 8080) e **nenhum segredo é copiado para a imagem** — as credenciais
entram só por ambiente, em runtime.

### Variáveis de ambiente

O datasource é o único obrigatório se você sair do default. As do sugeridor são opcionais:
**sem chave, a aplicação responde pelo fake**, sem nenhuma chamada de rede.

| Variável | Default | Para que serve |
|---|---|---|
| `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | `jdbc:postgresql://localhost:5432/ll`, `postgres`, `pw` | banco de desenvolvimento |
| `LEDGERLENS_SUGGESTER_API_KEY` | vazio | liga o `HttpAccountSuggester`; ausente ou em branco ⇒ fake |
| `LEDGERLENS_SUGGESTER_BASE_URL` | `https://api.openai.com` | raiz do provedor, **sem path** |
| `LEDGERLENS_SUGGESTER_MODEL` | `gpt-4o-mini` | nome do modelo no provedor |
| `LEDGERLENS_SUGGESTER_PATH` | `/v1/chat/completions` | caminho do chat, usado pela sugestão de conta e pela importação de extrato; a Hive usa `/api/v3/chat/completions` |
| `LEDGERLENS_SUGGESTER_TIMEOUT_MS` | `10000` | tempo máximo da chamada; estourar é `502`, não `500` |
| `LEDGERLENS_SUGGESTER_MAX_CANDIDATES` | `30` | quantas contas vão no prompt |
| `DEMO_USER` / `DEMO_PASSWORD` | **sem default** | usuário único do HTTP Basic; ausentes, a aplicação **não sobe** |
| `RATE_LIMIT_SUGGEST_PER_MINUTE` | `5` | cota de `POST /transactions/suggest-account`, por IP. **Na demo pública use `30`** (ver abaixo) |
| `RATE_LIMIT_DEFAULT_PER_MINUTE` | `60` | cota dos demais endpoints, por IP |
| `RATE_LIMIT_BUCKET_TTL` | `10m` | tempo sem uso até o balde do IP sair do cache |
| `RATE_LIMIT_MAX_BUCKETS` | `10000` | teto de baldes em memória |
| `LEDGERLENS_CORS_ALLOWED_ORIGINS` | vazio (nenhuma origem) | origens do front autorizadas a chamar a API, separadas por vírgula |
| `PORT` | `8080` | porta HTTP (o Render injeta) |

Para ligar o provedor real, exporte as variáveis no ambiente de quem roda a aplicação:

```bash
LEDGERLENS_SUGGESTER_API_KEY="$SUA_CHAVE" \
LEDGERLENS_SUGGESTER_BASE_URL=https://api-cdn.thehive.ai \
LEDGERLENS_SUGGESTER_MODEL=deepseek-ai/deepseek-v4.1-flash-1017 \
LEDGERLENS_SUGGESTER_PATH=/api/v3/chat/completions \
./mvnw spring-boot:run
```

> **A chave nunca vai no código nem no git.** Ela só entra por variável de ambiente, não tem
> default no `application.yaml` e não deve ser colada em arquivo versionado, script de exemplo
> nem histórico de shell compartilhado.

O adaptador HTTP foi exercitado à mão contra a API da Hive em 03/12/2026; o resultado e o que
ele **não** prova estão na inspeção de 03/12 em [`docs/STATUS.md`](docs/STATUS.md).

### Segurança da demo

A API exige **HTTP Basic** em tudo, exceto `/actuator/health`, `/swagger-ui/**` e
`/v3/api-docs/**`. É uma demo: existe **um único usuário em memória**, sem cadastro, papéis,
escopo por cliente nem revogação.

**Credenciais.** Vêm sempre do ambiente, `DEMO_USER` e `DEMO_PASSWORD`, e **não têm default**:
sem elas a aplicação falha na subida com mensagem clara, em vez de subir com credencial
previsível. Nos perfis `dev` e `test` o valor é fixo e óbvio: `demo`/`demo`.

```bash
# subir com credencial própria
DEMO_USER=alice DEMO_PASSWORD='uma-senha-longa' ./mvnw spring-boot:run

# chamar a API
curl -s -u demo:demo http://localhost:8080/accounts
curl -s -u "$DEMO_USER:$DEMO_PASSWORD" http://localhost:8080/transactions?limit=5
```

Sem credencial, a resposta é `401` em `application/problem+json` (mesmo formato dos demais
erros) **sem** o header `WWW-Authenticate`. Isso é deliberado: esse header faz o navegador
abrir o popup nativo de autenticação e, num `fetch`, o Chrome intercepta a resposta — o app
nunca recebe o `401`, e login e sessão expirada deixam de ser tratáveis em JavaScript. A
credencial vai no header `Authorization`, então o challenge não acrescenta nada ao contrato.

**Swagger.** `/swagger-ui.html` é público, mas o "Try it out" precisa de login: clique em
**Authorize** (cadeado), escolha `basicAuth` (ou `basic`), informe `DEMO_USER`/`DEMO_PASSWORD` e
confirme. O springdoc passa a enviar `Authorization: Basic ...` em cada chamada.

**Rate limit por IP**, aplicado **antes da autenticação** (tentativa com senha errada também
paga a cota), em memória, com buckets do Bucket4j guardados num cache Caffeine que expira
baldes sem uso em 10 minutos e tem teto de 10.000:

| Categoria | Cota | Escopo |
|---|---|---|
| `POST /transactions/suggest-account` | 5 / min | por IP |
| demais endpoints | 60 / min | por IP |
| `/actuator/health` | sem limite | — |

Ao estourar, a resposta é `429` em `problem+json` com o header `Retry-After` em segundos e o
campo `code: "RATE_LIMITED"` — o front decide por ele que precisa esperar, sem interpretar
texto. As duas categorias têm baldes independentes: gastar o extrato não consome a cota de
sugestão. Preflight `OPTIONS` não consome cota, e `/actuator/health` fica fora do limite.

**Valor recomendado para a demo: `RATE_LIMIT_SUGGEST_PER_MINUTE=30`.** O default versionado
continua `5` de propósito: o endpoint gasta token de provedor externo, e um laço acidental de
qualquer cliente custaria caro. Numa demonstração ao vivo, porém, 5/min aperta — a tela sugere
uma conta por descrição digitada, e uma sequência de tentativas com debounce já chega perto do
teto. `30` dá folga para a sessão de demo e continua protegendo o provedor. Configure no
ambiente do Render:

```bash
RATE_LIMIT_SUGGEST_PER_MINUTE=30
```

A cota geral de `60/min` cobre com folga a sequência normal da tela (1 sugestão + ~10 listagens
+ 2 postagens), e é provada em `DemoFlowRateLimitTest`, que roda com **as cotas padrão** e não
com cotas reduzidas.

**IP real atrás do proxy.** `application.yaml` liga `server.forward-headers-strategy: framework`
porque o Render termina TLS num proxy e encaminha `X-Forwarded-For`. Com essa configuração o
Spring reescreve a requisição a partir do header e `request.getRemoteAddr()` devolve o IP do
cliente — sem isso todo mundo cairia no IP do proxy, num balde só. O header **não** é lido na
mão de propósito: fora desse mecanismo ele é forjável, e o cliente escolheria o próprio balde.

**CORS.** A API só aceita chamadas de navegador das origens configuradas em
`LEDGERLENS_CORS_ALLOWED_ORIGINS` (propriedade `ledgerlens.cors.allowed-origins`), lista
separada por vírgula. **O padrão é vazio**: em produção nenhuma origem é liberada sem
configuração explícita, e não há `*` em lugar nenhum.

```bash
# uma origem
LEDGERLENS_CORS_ALLOWED_ORIGINS=https://ledgerlens.pages.dev ./mvnw spring-boot:run

# várias, separadas por vírgula (sem espaço é o mais seguro)
LEDGERLENS_CORS_ALLOWED_ORIGINS=https://ledgerlens.pages.dev,https://staging.ledgerlens.pages.dev
```

O valor é a **origem**, não a URL completa: `https://ledgerlens.pages.dev`, **sem barra no
final**. Com barra o navegador não casa a origem e toda chamada falha no preflight. Os perfis
`dev` e `test` liberam `http://localhost:5173` (o Vite).

Origens liberadas recebem `Access-Control-Allow-Headers` com `Authorization`,
`Content-Type` e `Idempotency-Key`, e leem `Retry-After` e `X-RateLimit-Remaining` via
`Access-Control-Expose-Headers` — sem isso o front não sabe quanto esperar num `429`.
`allowCredentials` fica desligado (Basic vai no header, não em cookie).

### Testar (comando executado)

```bash
./mvnw -B verify
```

Resultado nesta inspeção: **324 testes, 0 falhas, `BUILD SUCCESS`**.

| Classe | Testes | O que prova |
|--------|-------:|-------------|
| `LedgerSchemaTest` | 10 | Constraints do schema (SQLState) |
| `JdbcLedgerRepositoryTest` | 13 | Gravação, leitura, idempotência, rollback, retry em transação do chamador |
| `JdbcLedgerRepositoryBalanceTest` | 9 | Saldo em SQL e paridade com o domínio nos 5 tipos de conta |
| `JdbcLedgerRepositoryConcurrencyTest` | 2 | Duas threads na mesma chave: 1 `POSTED` + 1 `DUPLICATE` |
| `JdbcAccountRepositoryTest` | 13 | Round-trip de conta, `IN (:ids)`, `findById`, `findAll` e sua ordem `name, currency`, unicidade `(name, currency)`, PK ≠ regra de negócio |
| `PostTransactionServiceTest` | 10 | Caso de uso: validação de contas, `POSTED`/`DUPLICATE`, conflito, atomicidade |
| `AccountBalanceServiceTest` | 3 | Saldo pela aplicação e 404 na conta inexistente |
| `AccountBalanceServiceErrorTest` | 3 | Falha de infraestrutura propaga e não vira 404 |
| `AccountQueryServiceTest` | 8 | `findById`/`findAll` contra Postgres; ausência vira 404, lista vazia não; página com saldo composto (inclusive 0 e negativo) |
| `SuggestionTest` | 5 | `confidence` em `[0,1]`: aceita as bordas, recusa fora, recusa `NaN` |
| `KeywordAccountSuggesterTest` | 8 | Casamento por palavra, sem caixa/acento, e desempate determinístico (nome, depois id) independente da ordem de entrada |
| `CandidateAccountSelectorTest` | 10 | Corte em 30 contas, casadas primeiro, ordem determinística, palavra curta não promove |
| `AccountSuggestionServiceTest` | 10 | Id alucinado vira vazio com `0.0`, limiar de `0.5`, lista vazia não chama o provedor, falha do provedor vira `502`, nada é gravado. **Mocka o seletor** — ver limitação na seção 6 |
| `HttpAccountSuggesterTest` | 19 | Protocolo *chat completions* contra um `HttpServer` local: `Bearer`, prompt, parse, tipos, `confidence` fora de `[0,1]`, status de erro, timeout, host inalcançável. **Nenhum provedor real** |
| `SuggesterConfigurationTest` | 6 | Sem chave ⇒ fake; chave em branco ⇒ fake; com chave ⇒ HTTP; path e limite vêm da propriedade |
| `AccountSuggestionControllerTest` | 10 | `POST /transactions/suggest-account`: 200 com sugestão, 200 vazio, 400 (branco, ausente, 201 caracteres, JSON torto), 502 sem vazar interno |
| `AccountSuggestionEndToEndTest` | 6 | Servidor + Postgres reais; conta sugerida existe no banco, o corte de candidatas vale na borda e a contagem das 3 tabelas não muda |
| `TransactionControllerTest` | 11 | Tradução de exceção para 201/200/409/422/400, agora com `code` e `message` |
| `AccountControllerTest` | 18 | `POST /accounts` (201/409/400), `GET /accounts` (200, com `balanceCents`), `GET /accounts/{id}` (200/404/400), `GET /accounts/{id}/balance` (200/404/400) |
| `JdbcLedgerRepositoryAccountBalancesTest` | 5 | Saldo em lote para a listagem: 5 tipos de conta, conta sem lançamento = 0, paridade com `balanceOf`, 1 query por página (não 1+N) |
| `DemoFlowRateLimitTest` | 2 | Cotas **padrão**: 1 sugestão + 10 GETs + 2 POSTs sem 429; estouro traz `code: RATE_LIMITED` + `Retry-After` |
| `ApiEndToEndTest` | 12 | Servidor + Postgres reais: criação e leitura de conta seguindo o `Location`, `500` sem detalhe interno, idempotência, 409, 422, 400, 404, 401 — todos com `code`; as duas violações contábeis com codes distintos |
| `TransactionListingIndexTest` | 3 | O índice `(occurred_at DESC, id DESC)` existe e o planner o usa no keyset |
| `EntryOccurredAtTest` | 4 | `entry.occurred_at` sincronizado pelo banco; valor divergente é corrigido |
| `EntryOccurredAtRecoveryTest` | 4 | O trigger corrige a cópia desnormalizada mesmo em escrita fora da aplicação |
| `JdbcLedgerRepositoryAccountListingTest` | 10 | Extrato por conta: filtro, dedup de transferência interna, keyset, página não trunca |
| `JdbcLedgerRepositoryListingTest` | 7 | Extrato: ordem, desempate por id, paginação sem repetir/pular, inserção concorrente |
| `JdbcLedgerRepositoryQueryCountTest` | 2 | Página cheia custa 2 queries, não 1+N (medido no datasource) |
| `JdbcAccountRepositoryPaginationTest` | 4 | `OFFSET` de contas: total, página além do fim, ordem total |
| `TransactionListingControllerTest` | 17 | `GET /transactions`: default, cursor opaco, `limit`, `400` |
| `TransactionListingEndToEndTest` | 11 | Extrato e envelope de contas pela borda HTTP real, incluindo `balanceCents` por conta e paridade com `/balance` |
| `ProblemDetailsEndToEndTest` | 5 | 405/415/406/rota inexistente em `problem+json`; `500` no formato legado e sem vazar interno |
| `DemoCredentialsTest` | 6 | Credencial sem default: branca, curta ou ausente não sobe |
| `SecurityAuthenticationTest` | 9 | Basic na borda real: 401 sem `WWW-Authenticate`, 401 em `problem+json` com `code`, health e swagger públicos, preflight sem auth |
| `SecurityCorsTest` | 8 | Preflight de GET e de POST /transactions sem auth e sem cota; allow-headers/expose corretos; 401 e 429 com `Allow-Origin` |
| `RateLimitTest` | 5 | Buckets por IP e por categoria, health fora do limite, 401 não vira 429 (cotas reduzidas para o cenário caber) |
| `SuggestionHoldsNoTransactionTest` | 2 | Leitura das candidatas dentro da transação; chamada ao provedor fora dela |
| `CreateAccountCommandTest` | 4 | Id gerado no servidor, campos obrigatórios, formato delegado ao domínio |
| `IdempotencyContentTest` | 7 | Identidade da idempotência (descrição + multiconjunto de lançamentos) |
| `AccountTest` | 7 | Invariantes de `Account` |
| `LedgerTest` | 7 | Regras em memória, incluindo concorrência |
| `TransactionTest` | 8 | Invariantes de `Transaction`/`Entry`, com as duas exceções contábeis específicas e a compatibilidade com a base |
| `LedgerlensApplicationTests` | 1 | Contexto sobe com o schema migrado |

Endpoints da etapa 4:

| Endpoint | Respostas |
|----------|-----------|
| `POST /accounts` | `201` criada (devolve o `id` gerado e `Location: /accounts/{id}`) · `409` já existe `(name, currency)` · `400` corpo inválido (campo ausente, moeda fora de `[A-Z]{3}`, `type` desconhecido) |
| `GET /accounts` | `200` com envelope `{items, page, size, total}`, ordenado por `name` e `currency`, e **cada item traz `balanceCents`** (saldo derivado) · lista vazia é `{"items":[],"total":0}` com `200`, não `404` · `400` para `page`/`size` fora da faixa |
| `GET /accounts/{id}` | `200` com a conta · `404` conta inexistente · `400` id que não é UUID |
| `GET /accounts/{id}/balance` | `200` com `balanceCents` · `404` conta inexistente · `400` id que não é UUID |
| `POST /transactions` | `201` gravado · `200` duplicata (devolve a original) · `409` chave com conteúdo diferente · `422` regra violada (desbalanceada, conta inexistente, valor ≤ 0; cada caso com `code` próprio) · `400` pedido malformado ou sem `Idempotency-Key` |
| `GET /transactions` | `200` com `{items, nextCursor}` paginado por keyset · `?accountId=` filtra o extrato de uma conta · `400` para `limit` fora de `[1,100]` ou `cursor` inválido · `404` para `accountId` inexistente |
| `GET /actuator/health` | `200 {"status":"UP"}` |
| `GET /v3/api-docs` | `200`, agora com os paths reais |
| qualquer endpoint | `500` erro inesperado (bug, estado impossível) · corpo sem detalhe interno: sem stack trace, sem nome de exceção, sem mensagem de código |

Erros usam RFC 9457 (`application/problem+json`) **mais dois campos estáveis**: `code` e
`message`. O front decide por `code`, nunca por texto; `message` é o texto legível e hoje
espelha `detail`. O vocabulário é fechado e vive em `ErrorCode`:

| `code` | Status | Quando |
|---|---|---|
| `UNAUTHORIZED` | `401` | credencial ausente ou inválida |
| `ACCOUNT_NOT_FOUND` | `404` | conta inexistente (leitura, saldo ou filtro do extrato) |
| `ACCOUNT_ALREADY_EXISTS` | `409` | `(name, currency)` já existente |
| `IDEMPOTENCY_KEY_CONFLICT` | `409` | mesma chave com conteúdo diferente |
| `TRANSACTION_TOO_FEW_ENTRIES` | `422` | menos de 2 lançamentos |
| `TRANSACTION_UNBALANCED` | `422` | débitos ≠ créditos |
| `TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE` | `422` | `amountCents <= 0` |
| `TRANSACTION_ACCOUNT_NOT_FOUND` | `422` | conta citada na transação não existe (traz `missingAccountIds`) |
| `SUGGESTION_PROVIDER_UNAVAILABLE` | `502` | falha do provedor de sugestão |
| `INVALID_REQUEST_BODY` | `400` | campo ausente/branco, lista vazia |
| `MALFORMED_REQUEST_BODY` | `400` | JSON malformado ou tipo inválido |
| `MISSING_HEADER` | `400` | falta `Idempotency-Key` |
| `INVALID_PARAMETER` | `400` | parâmetro que não converte (ex.: id não-UUID) |
| `INVALID_CURSOR` | `400` | cursor ilegível |
| `INVALID_PAGINATION` | `400` | `page`/`size`/`limit` fora da faixa |
| `RATE_LIMITED` | `429` | cota estourada (traz `retryAfterSeconds`) |

O contrato completo, com exemplo de corpo para cada caso, está em
[`docs/api-contract.md`](docs/api-contract.md). Erros que **nenhum** handler nosso trata — 405,
415, 406 e rota inexistente — saem em `problem+json` **sem** `code`, porque
`spring.mvc.problemdetails.enabled` está ligado em `application.yaml`; nesses o cliente decide
pelo status. O default do Boot é `false`; sem essa linha, esses erros
saem no formato legado (`timestamp/error/path`) em `application/json`, mesmo com os handlers de
negócio funcionando. Os dois lados são provados em `ProblemDetailsEndToEndTest`.

A única exceção é o `500`, que vem do tratamento padrão do Spring e não de um handler nosso: o
corpo é `{"timestamp":...,"status":500,"error":"Internal Server Error","path":...}` — sem
`code`, sem `detail` e sem `message`, e nada de stack trace, nome de classe ou mensagem de
exceção. A propriedade acima **não** muda esse caso: erro não tratado vai para o
`BasicErrorController`,
fora do handler que ela habilita, e o teste fixa esse formato de propósito. Isso é deliberado:
não existe `@ExceptionHandler` para `IllegalArgumentException` genérico, porque transformar bug
de programação em "o pedido do cliente está errado" (`422`) esconde o defeito. O caminho é
provado ponta a ponta em `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` e em
`ProblemDetailsEndToEndTest.unexpectedErrorStaysLegacyJsonWithoutLeakingInternals`, que gravam
uma linha que o domínio recusaria e conferem que o corpo não contém `java.`, `at com.github`
nem texto de exceção.

O `POST /accounts` não aceita `id` no corpo: o servidor gera, então o cliente não colide com
PK. O conflito de nome é decidido pela constraint `account_name_currency_key` (migration `V2`),
via `ON CONFLICT (name, currency) DO NOTHING`, e traduzido para
`AccountAlreadyExistsException` → `409`.

Por que `GET /accounts` não é `404` quando vazio: o recurso da URL é a **coleção**, e ela existe
com zero elementos. `404` fica reservado para `GET /accounts/{id}` com id que não está no banco —
nesse caso o recurso individual pedido não existe.

### Fluxo completo com `curl`

Com o banco do passo anterior de pé e a aplicação rodando, o roteiro abaixo exercita a API
inteira. Cada passo indica o status esperado; os oito primeiros são de conta, os demais cobrem
transação e saldo.

```bash
B=http://localhost:8080
# Credencial da demo (Basic). Em dev/test o padrão é demo/demo; fora deles, o que
# estiver em DEMO_USER/DEMO_PASSWORD.
AUTH="${DEMO_USER:-demo}:${DEMO_PASSWORD:-demo}"

# 1) lista vazia -> 200 [] (a coleção existe, só não tem elemento)
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts

# 2) cria a conta de débito -> 201 e Location: /accounts/{id}
curl -s -u "$AUTH" -i -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"name":"Conta Corrente","currency":"BRL","type":"ASSET"}'

# 3) cria a conta de crédito -> 201
curl -s -u "$AUTH" -i -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"name":"Conta Receita","currency":"BRL","type":"REVENUE"}'

# 4) mesmo (name, currency) -> 409 vindo da constraint
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"name":"Conta Corrente","currency":"BRL","type":"ASSET"}'

# 5) campo obrigatório ausente -> 400, sem tocar no banco
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"currency":"BRL","type":"ASSET"}'

# 6) moeda fora do ISO 4217 -> 400
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"name":"Caixa","currency":"BITCOIN","type":"ASSET"}'
```

Guarde os ids devolvidos nos passos 2 e 3 e siga:

```bash
CHK_ID=<id devolvido no passo 2>
REV_ID=<id devolvido no passo 3>

# 7) leitura da coleção -> 200 com envelope {items, page, size, total}
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts

# 7b) paginado: page é 0-based e size tem teto de 200
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' "$B/accounts?page=0&size=1"

# 8) leitura individual -> 200
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts/$CHK_ID

# 9) id inexistente -> 404
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts/99999999-9999-9999-9999-999999999999

TX="{\"description\":\"Pix\",\"entries\":[{\"accountId\":\"$CHK_ID\",\"direction\":\"DEBIT\",\"amountCents\":10000},{\"accountId\":\"$REV_ID\",\"direction\":\"CREDIT\",\"amountCents\":10000}]}"

# 10) posta a transação -> 201
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: e2e-1' -d "$TX"

# 11) repete a mesma chave e o mesmo conteúdo -> 200 com o MESMO id
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: e2e-1' -d "$TX"

# 12) mesma chave, descrição diferente -> 409
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: e2e-1' -d "${TX/Pix/Pix outra}"

# 13) desbalanceada -> 422
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: e2e-2' \
  -d "{\"description\":\"Torta\",\"entries\":[{\"accountId\":\"$CHK_ID\",\"direction\":\"DEBIT\",\"amountCents\":500},{\"accountId\":\"$REV_ID\",\"direction\":\"CREDIT\",\"amountCents\":400}]}"

# 14) conta inexistente -> 422 com a lista de ids que faltaram
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: e2e-3' \
  -d "{\"description\":\"Fantasma\",\"entries\":[{\"accountId\":\"$CHK_ID\",\"direction\":\"DEBIT\",\"amountCents\":100},{\"accountId\":\"99999999-9999-9999-9999-999999999999\",\"direction\":\"CREDIT\",\"amountCents\":100}]}"

# 15) sem Idempotency-Key -> 400
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions -H 'Content-Type: application/json' -d "$TX"

# 16) saldo da conta de débito -> 200 com 10000 centavos
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts/$CHK_ID/balance

# 17) saldo da conta de crédito -> 200 com 10000 centavos
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts/$REV_ID/balance

# 18) saldo de conta inexistente -> 404
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' $B/accounts/99999999-9999-9999-9999-999999999999/balance

# 19) sugere a conta pela descrição -> 200 com accountId e confidence
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d '{"description":"Conta Corrente"}'

# 20) descrição sem casamento -> 200 com confidence 0.0 e SEM accountId
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d '{"description":"Combustível do carro"}'

# 21) descrição em branco -> 400
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d '{"description":"   "}'

# 22) descrição com 201 caracteres -> 400
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d "{\"description\":\"$(printf 'a%.0s' {1..201})\"}"

# 23) extrato, primeira página -> 200 com items e, se houver mais, nextCursor
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' "$B/transactions?limit=2"

# 23b) extrato de uma conta só; conta inexistente -> 404
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' "$B/transactions?accountId=$CHK_ID&limit=2"

# 24) próxima página: devolva o nextCursor recebido no parâmetro cursor
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' "$B/transactions?limit=2&cursor=<nextCursor da resposta anterior>"

# 25) limit acima do teto -> 400
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' "$B/transactions?limit=101"
```

O extrato não tem `total`: o fim é sinalizado pela **ausência** de `nextCursor`. É a diferença
central em relação a `GET /accounts`, que tem `total` porque contar contas é barato.

Executado contra o jar e um Postgres 17 reais, os 18 primeiros passos responderam os status
acima — com a ressalva de que, desde a paginação, o passo 1 devolve
`{"items":[],"page":0,"size":50,"total":0}` e não mais `[]`; o status `200` não mudou.
Os passos 19–22 vêm da etapa 5 e têm cobertura equivalente em
`AccountSuggestionEndToEndTest`. Os passos 23–25 são do extrato e têm cobertura em
`TransactionListingEndToEndTest` (paginação completa, cursor opaco e `limit` fora da faixa);
**esses três não foram executados à mão**, só pela suíte. Entre execuções, limpe o banco:
`TRUNCATE TABLE entry, transaction, account` — sem isso o passo 4 deixa de ser o primeiro
conflito.

### Sugestão de conta

`POST /transactions/suggest-account` responde qual conta existente provavelmente corresponde a
uma descrição. **É consulta: nunca grava nada.**

Para o exemplo abaixo existir, crie antes a conta que deve ser sugerida (`POST /accounts`) e
guarde o `id` devolvido:

```bash
B=http://localhost:8080
# Credencial da demo (Basic). Em dev/test o padrão é demo/demo; fora deles, o que
# estiver em DEMO_USER/DEMO_PASSWORD.
AUTH="${DEMO_USER:-demo}:${DEMO_PASSWORD:-demo}"

curl -s -u "$AUTH" -i -X POST $B/accounts -H 'Content-Type: application/json' \
  -d '{"name":"Mercado","currency":"BRL","type":"EXPENSE"}'
```

```http
HTTP/1.1 201 Created
Location: /accounts/6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c
Content-Type: application/json

{"id":"6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c","name":"Mercado","currency":"BRL","type":"EXPENSE"}
```

Com a conta no banco, a sugestão é uma chamada só:

```bash
# com sugestão: accountId presente e confidence acima do limiar
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d '{"description":"Compra no mercado"}'
```

```json
{"accountId":"6f1c2a9e-3b4d-4e8f-9a1c-2d3e4f5a6b7c","confidence":0.97}
```

Quando o provedor não reconhece a descrição — ou reconhece com confiança abaixo de `0.5` —,
o `accountId` é **omitido** e só `confidence` volta. O status continua `200`:

```bash
# sem sugestão: só confidence, sem accountId
curl -s -u "$AUTH" -w '\nHTTP=%{http_code}\n' -X POST $B/transactions/suggest-account \
  -H 'Content-Type: application/json' -d '{"description":"pagamento ref 8841 loja do centro"}'
```

```json
{"confidence":0.3}
```

O `0.3` importa: ele diz "reconheci de longe", diferente de `0.0`, que diz "não reconheci
nada". O `accountId` só aparece quando a confiança passa do limiar.

| Status | Quando | Corpo |
|--------|--------|-------|
| `200` | sempre que o pedido é válido | `{"accountId": "...", "confidence": 1.0}` |
| `200` | sem conta, sem casamento, id inexistente ou confiança `< 0.5` | `{"confidence": 0.0}` ou `{"confidence": 0.4}` — sem `accountId` |
| `400` | corpo inválido: descrição ausente, em branco ou com mais de 200 caracteres; JSON malformado | `application/problem+json` |
| `405`/`415` | método ou media type errado, tratados pelo próprio Spring | `application/problem+json` pela propriedade `spring.mvc.problemdetails.enabled` |
| `502` | o provedor de sugestão falhou | `application/problem+json`, sem detalhe interno |

O `accountId` é **omitido** quando não há sugestão confiável; `confidence` aparece sempre, para
distinguir "não reconheci nada" (`0.0`) de "reconheci de longe" (por exemplo `0.4`). O limiar
`0.5` é `AccountSuggestionService.MIN_CONFIDENCE`, constante única e nomeada. A decisão de
revelar ou não o id é da aplicação, não do provedor.

#### Qual provedor responde

Dois adaptadores implementam a mesma porta `AccountSuggester`, e a escolha é uma só variável:

| Configuração | Adaptador | Rede |
|---|---|---|
| sem `LEDGERLENS_SUGGESTER_API_KEY` (padrão) | `KeywordAccountSuggester` — casamento de palavras | nenhuma |
| com `LEDGERLENS_SUGGESTER_API_KEY` | `HttpAccountSuggester` — modelo remoto | sim |

```bash
# OpenAI
LEDGERLENS_SUGGESTER_API_KEY=sk-... \
LEDGERLENS_SUGGESTER_MODEL=gpt-4o-mini \
LEDGERLENS_SUGGESTER_BASE_URL=https://api.openai.com \
./mvnw spring-boot:run

# Hive, que serve chat em /api/v3/chat/completions
LEDGERLENS_SUGGESTER_API_KEY=... \
LEDGERLENS_SUGGESTER_MODEL=deepseek-ai/deepseek-v4.1-flash-1017 \
LEDGERLENS_SUGGESTER_BASE_URL=https://api-cdn.thehive.ai \
LEDGERLENS_SUGGESTER_PATH=/api/v3/chat/completions \
./mvnw spring-boot:run
```

A base URL é só a raiz. Se ela já incluir um path, o caminho final sai duplicado e o provedor
responde 404, que vira `502`.

| Propriedade (env) | Default | Para que serve |
|---|---|---|
| `ledgerlens.suggester.api-key` (`LEDGERLENS_SUGGESTER_API_KEY`) | vazio | ausente ou em branco ⇒ fake. **Sem default no YAML**: chave versionada é chave vazada |
| `ledgerlens.suggester.base-url` (`LEDGERLENS_SUGGESTER_BASE_URL`) | `https://api.openai.com` | raiz do provedor, **sem path**. O path vem da propriedade abaixo |
| `ledgerlens.suggester.model` (`LEDGERLENS_SUGGESTER_MODEL`) | `gpt-4o-mini` | nome do modelo no provedor |
| `ledgerlens.suggester.timeout-ms` (`LEDGERLENS_SUGGESTER_TIMEOUT_MS`) | `10000` | tempo máximo da chamada; estourar é `502`, não `500` |
| `ledgerlens.suggester.path` (`LEDGERLENS_SUGGESTER_PATH`) | `/v1/chat/completions` | caminho do endpoint de chat. A Hive usa `/api/v3/chat/completions` |
| `ledgerlens.suggester.max-candidates` (`LEDGERLENS_SUGGESTER_MAX_CANDIDATES`) | `30` | quantas contas vão no prompt; o corte põe as que casam com a descrição primeiro |

O adaptador HTTP não muda o contrato: mesma `Suggestion`, mesma validação de id na aplicação,
mesmo `502` em falha. Ele **não** julga se o id existe — isso continua sendo da aplicação — e
**não** aplica o limiar. Toda resposta fora do esperado (status de erro, envelope sem
`content`, conteúdo que não é JSON, UUID malformado, `confidence` fora de `[0,1]`, timeout, host
inalcançável) vira `SuggestionProviderException` e, na borda, `502`. Devolver `200` vazio nesses
casos esconderia indisponibilidade atrás de sucesso.


## 4. Estrutura de packages

```
com.github.devnic0las.ledgerlens
├── api                         ErrorCode (vocabulário fechado de `code`),
│                               ApiProblems (fábrica de problem+json com code/message)
├── account/api                 AccountController (POST /accounts, GET /accounts,
│                               GET /accounts/{id}, GET /accounts/{id}/balance)
├── account/application         CreateAccountService, CreateAccountCommand,
│                               AccountQueryService (findPageWithBalances),
│                               AccountBalanceService, AccountWithBalance,
│                               AccountPageWithBalances,
│                               AccountSuggestionService (limiar MIN_CONFIDENCE),
│                               CandidateAccountReader (transação curta da leitura),
│                               CandidateAccountSelector (corte do prompt)
├── account/domain              Account, AccountType, AccountRepository (porta),
│                               AccountSuggester (porta), Suggestion
├── account/domain/exception    AccountAlreadyExistsException, AccountNotFoundException,
│                               SuggestionProviderException
├── account/infra               JdbcAccountRepository (adaptador JDBC),
│                               KeywordAccountSuggester (fake por palavras-chave),
│                               HttpAccountSuggester (modelo remoto),
│                               SuggesterConfiguration (escolhe um dos dois)
├── ledger/api                  TransactionController (POST /transactions,
│                               POST /transactions/suggest-account), ApiExceptionHandler
├── ledger/application          PostTransactionService, PostTransactionCommand
├── ledger/domain               Ledger, Transaction, Entry, Direction, PostResult,
│                               LedgerRepository (porta), IdempotencyContent,
│                               exception/{TooFewEntriesException,
│                               UnbalancedTransactionException, InvalidTransactionException,
│                               InvalidEntryException, IdempotencyConflictException,
│                               AccountsNotFoundException}
├── ledger/infrastructure       JdbcLedgerRepository (adaptador JDBC)
├── security                    SecurityConfiguration (Basic auth stateless),
│                               DemoCredentials (credencial sem default),
│                               RateLimitFilter (Bucket4j + Caffeine, por IP),
│                               ProblemDetail EntryPoint/AccessDenied (401/403 em RFC 9457)
└── LedgerlensApplication       bootstrap Spring Boot
```

**Regra de dependência:** a camada de domínio não conhece Spring, SQL nem persistência.
Os subpacotes `account/domain` e `ledger/domain` não têm nenhum import de
`org.springframework`, nenhuma chamada `JdbcClient`/`sql(...)` e nenhum SQL literal
(verificado por grep com escopo em `*/domain/`).

O fluxo de dependência é sempre para dentro:

- **`domain`** contém o modelo, as invariantes e as **portas** `LedgerRepository`,
  `AccountRepository` e `AccountSuggester`. Não conhece JDBC, REST, Spring nem
  `TransactionTemplate` — e não conhece provedor de IA nenhum: quem decide como sugerir é o
  adaptador em `infra`.
- **`application`** depende **só do domínio** e orquestra os casos de uso. É onde vive
  `@Transactional`: a fronteira transacional é uma decisão de caso de uso, não do controller
  nem do adaptador. Nenhuma classe daqui importa algo de `infra`.
- **`infra`/`infrastructure`** depende do domínio e **implementa as portas** — é onde vivem o
  SQL e o Spring de persistência.
- **`api`** é o adaptador de entrada: traduz HTTP em comando e exceção em status. Não contém
  regra de negócio; a validação de forma do corpo fica no DTO e a de domínio no construtor.
- **Domínio e infraestrutura nunca apontam para fora.** Quem liga as pontas é o Spring.

`account/domain` importa `ledger/domain/Direction` (via `AccountType.normalSide()`) e
`ledger/domain` importa `account/domain/Account` (em `Ledger`). É um ciclo entre pacotes de
domínio — aceitável hoje, mas a resolver se um dos dois crescer.

## 5. Estado atual

| # | Etapa | Estado |
|---|-------|--------|
| 1 | Schema Flyway e persistência JDBC | **CONCLUÍDA** — `V1`, `JdbcLedgerRepository`, constraints provadas por SQLState |
| 2 | Saldo calculado em SQL | **CONCLUÍDA** — uma query, sem coluna de saldo, paridade com o domínio nos 5 tipos |
| 3 | Idempotência e atomicidade no banco | **CONCLUÍDA** — `ON CONFLICT DO NOTHING`, concorrência testada, retry em transação do chamador |
| 4 | API REST | **CONCLUÍDA** — `POST /accounts`, `GET /accounts`, `GET /accounts/{id}`, `GET /accounts/{id}/balance`, `POST /transactions`; erros em RFC 9457 |
| 5 | Fechamento (e2e + README) | **CONCLUÍDA** — suíte com 129 testes na época e fluxo `curl` de 18 passos contra servidor e Postgres reais |
| 6 | IA: contrato de sugestão de conta | **CONCLUÍDA (contrato)** — porta `AccountSuggester`, `Suggestion`, `POST /transactions/suggest-account`, validado contra id alucinado |
| 7 | IA: adaptador de modelo real | **FUNCIONAL com provedor real** — `HttpAccountSuggester` (chat completions), ativado por `LEDGERLENS_SUGGESTER_API_KEY`. Exercitado à mão contra a Hive em 03/12/2026 (9 contas, 9 descrições); a suíte continua sem rede e sem chave, falando com um `HttpServer` local |
| 8 | IA: corte de candidatas | **CONCLUÍDA (corte)** — `CandidateAccountSelector` limita o prompt a 30 contas por padrão, priorizando as que casam com a descrição. O corte é em memória: a leitura ainda traz a tabela inteira |

O que funciona hoje, pela API e contra o Postgres: criar e ler contas (a listagem já traz o
saldo derivado de cada uma), postar transação com idempotência, consultar saldo derivado e
sugerir conta por descrição — com o fake ou com um provedor real, se houver chave. A API exige
HTTP Basic e tem rate limit por IP; erros saem em RFC 9457 com `code` + `message`. Não há
estorno nem imutabilidade imposta pelo banco — ver limitações. As leituras são paginadas: o
extrato por keyset (`nextCursor`) e a listagem de contas por `OFFSET` (`page`/`size` com
`total`). O contrato para consumidores está em
[`docs/api-contract.md`](docs/api-contract.md).

## 6. Decisões e limitações

Decisões registradas que afetam o comportamento:

- **Idempotência compara a descrição mais o multiconjunto de lançamentos.** `IdempotencyContent`
  exige `description` idêntica (byte a byte, sem `trim`) **e** compara os multiconjuntos de
  `(accountId, direction, amountCents)`. `occurredAt` e `id` ficam de fora de propósito: são
  gerados pelo servidor a cada tentativa, e incluí-los faria todo retry legítimo ser lido como
  conteúdo diferente. Consequência: repetir a chave com a mesma conta/direção/valor mas outra
  descrição é `409`, não `DUPLICATE`. A quantidade de cada lançamento conta: dois débitos de
  100 não são iguais a um de 200.
- **`PostResult` só tem `POSTED` e `DUPLICATE`.** Conteúdo divergente na mesma chave não é um
  resultado: é exceção (`IdempotencyConflictException`).
- **As violações contábeis são duas exceções, não uma.** `TooFewEntriesException` ("menos de
  dois lançamentos") e `UnbalancedTransactionException` ("débitos ≠ créditos") estendem
  `InvalidTransactionException`, que virou base abstrata. A regra contábil é a mesma de antes;
  o que mudou é o diagnóstico: cada violação tem seu `code` na borda
  (`TRANSACTION_TOO_FEW_ENTRIES` / `TRANSACTION_UNBALANCED`), e o front sabe o que corrigir sem
  ler texto. Quem já capturava a base continua funcionando — provado em `TransactionTest`.
- **Todo erro de negócio carrega `code` e `message`.** `code` é o contrato de máquina (o front
  decide por ele); `message` é o texto legível e hoje espelha `detail`. O vocabulário é fechado
  em `ErrorCode` e a fábrica é única (`ApiProblems`), para um typo não virar um `code` que
  nenhum cliente reconhece. 405/415/406/rota inexistente e o 500 não têm `code` — são do
  framework — e nesses casos o cliente decide pelo status.
- **O `@RestControllerAdvice` é `@Order(HIGHEST_PRECEDENCE)` por necessidade.** Com
  `spring.mvc.problemdetails.enabled`, o Boot registra um advice próprio (`@Order(0)`) que
  também trata 400 de validação, header ausente, JSON torto e tipo inválido. Sem a ordem
  explícita, era ele quem respondia — e os handlers de 400 do projeto viravam código morto,
  com o `detail` genérico do Spring. A ordem é o que faz o 400 sair com `code`.
- **`GET /accounts` compõe o saldo na camada de aplicação.** A porta do ledger ganhou
  `balancesOf(Collection<UUID>)`, que resolve a página inteira numa agregação só
  (`GROUP BY a.id`, `LEFT JOIN`), e `AccountQueryService.findPageWithBalances` junta página +
  saldos. O saldo continua derivado, nunca armazenado, e o cálculo é o mesmo de
  `balanceOf`: os dois compartilham a constante `SIGNED_ENTRY_AMOUNT` no adaptador, para a
  lista e a tela da conta não divergirem. O `balanceCents` aparece **só** na listagem;
  `POST /accounts` e `GET /accounts/{id}` mantêm o contrato antigo (responses separadas).
- **A validação acontece toda no construtor do domínio**, para que seja impossível construir
  uma transação inválida — inclusive vinda de um futuro adaptador.
- **O schema não duplica as regras do domínio.** O banco garante `amount_cents > 0`,
  `direction ∈ {DEBIT, CREDIT}`, `type` conhecido, FKs e unicidade da chave. Não há trigger
  que force débitos = créditos nem que impeça `UPDATE`/`DELETE` em `entry`.
- **`ON CONFLICT (idempotency_key) DO NOTHING` em vez de `catch (DuplicateKeyException)`.**
  Violar a `UNIQUE` no Postgres aborta a **transação inteira** (SQLState `25P02`), então o
  `catch` só funcionava quando `save` abria a própria transação. Com `ON CONFLICT` não há erro,
  a transação do chamador sobrevive e `save` funciona dentro de um `@Transactional`.
  A constraint é **nomeada** no `ON CONFLICT`: colisão de PK (`transaction_pkey`) continua
  subindo como `DuplicateKeyException` e nunca é confundida com idempotência.
- **Ordem obrigatória nos casos de uso: `save` primeiro, efeitos colaterais depois, e só se
  `POSTED`.** `DUPLICATE` é sucesso e **commita** o que veio antes na transação; um retry não
  pode debitar uma conta duas vezes. Conflito de idempotência marca a transação como
  rollback-only e nada commita — o serviço não deve capturar essa exceção, ela tem que
  propagar para virar `409` na API.
- **A ordem dos lançamentos não importa.** A idempotência compara multiconjunto e o domínio
  trata `entries` como conjunto de movimentos; `findById` ordena por `id` só para leitura
  estável.
- **`GET /accounts` ordena por `name, currency`, não por data de criação.** Não existe coluna de
  timestamp na tabela `account`; ordenar por `id` seria arbitrário (UUID v4 não é monotônico) e
  a ordem mudaria sem motivo entre chamadas. A ordem escolhida é a mesma da constraint de
  unicidade, o que também torna a saída previsível nos testes.
- **Leitura de conta e leitura de saldo são serviços diferentes.** `AccountQueryService` lê a
  conta; `AccountBalanceService` deriva o saldo. O recurso é outro, e manter junto faria a
  leitura de atributos depender da query de saldo. `findById` devolve `Optional` na porta e o
  serviço só lança `AccountNotFoundException` no caso vazio — ausência é valor explícito, não
  falha de infraestrutura.
- **A leitura das candidatas e a chamada ao provedor são transações diferentes.** A leitura
  fica em `CandidateAccountReader`, com `@Transactional(readOnly = true)`; o provedor é
  chamado depois que ela fecha. Com o fake isso era irrelevante, mas o adaptador HTTP espera
  até `timeout-ms` — uma chamada de rede dentro da transação seguraria a conexão do banco
  durante toda a espera. A leitura está num bean separado de propósito: `@Transactional` num
  método auto-invocado é ignorado pelo proxy do Spring, e a transação simplesmente não
  existiria. O custo aceito é que uma conta apagada entre a leitura e a validação ainda é
  sugerida, e o cliente recebe `404` ao usá-la.
- **A sugestão de conta é contrato, não modelo.** `AccountSuggester` é uma porta do domínio com
  duas implementações que não se conhecem: `KeywordAccountSuggester`, o fake determinístico por
  palavras-chave e sem rede, e `HttpAccountSuggester`, o adaptador de provedor real. O fake
  existe para testes e para o demo público continuar funcionando sem chave de API. Qual dos dois
  responde é decidido em `SuggesterConfiguration`; a porta e o serviço não mudam.
- **A aplicação valida o `accountId` que o provedor devolve.** Modelos inventam ids. Um id fora
  da lista de contas entregues ao provedor vira sugestão vazia com `confidence = 0.0` — **não**
  com o valor original, que daria a um id falso a mesma credibilidade de um verdadeiro. A mesma
  lista é consultada e comparada, sem janela entre ler e validar.
- **Abaixo do limiar o id é omitido, mas `confidence` é mantido.** `0.4` diz "quase"; `0.0` diz
  "nada". Zerar a confiança no caso de limiar baixo apagaria essa diferença. O limiar é
  `AccountSuggestionService.MIN_CONFIDENCE` (`0.5`), constante única: quem decide revelar o id é
  a aplicação, não o provedor.
- **Falha do provedor é `502`, não `500` e não `200` vazio.** `500` significa "nós quebramos";
  `502` significa "o serviço do qual dependemos quebrou". O detalhe da resposta é fixo e a causa
  original fica no log, porque mensagem de provedor pode conter URL interna e fragmento de
  prompt. Confundir "não sei" com "o provedor caiu" esconderia indisponibilidade atrás de um
  200.
- **`confidence` é a única coisa `double` no projeto.** É probabilidade, não dinheiro: não
  representa quantia, é limitada a `[0,1]` no construtor de `Suggestion` (inclusive `NaN`) e não
  entra em conta nenhuma. Dinheiro continua sendo `long` de centavos, sem exceção.
- **O `POST /transactions/suggest-account` não grava.** É `POST` porque carrega um corpo de
  texto livre e não é cacheável, não porque tenha efeito: o serviço é `readOnly` e o teste e2e
  compara a contagem de `account`, `transaction` e `entry` antes e depois.

Limitações conhecidas:

- **Projeto de demonstração, para uso local — com uma camada mínima de proteção.** Existe
  HTTP Basic com **um único usuário em memória** e rate limit por IP **em memória**, o que basta
  para uma demo e não substitui autenticação de produção: não há cadastro, papéis, escopo por
  cliente, revogação, nem limite distribuído. Como os buckets vivem no processo, **duas
  instâncias atrás de um load balancer dobram a cota efetiva**; num deploy com mais de uma
  réplica seria preciso um store compartilhado (Redis), o que está fora do escopo.
- **Lançamentos mutáveis no banco.** Não há `REVOKE`/trigger que impeça `UPDATE`/`DELETE` em
  `entry`. A imutabilidade hoje é garantida só pelo modelo Java.
- **O banco não valida balanceamento nem moeda.** Aceita transação desbalanceada e mistura de
  moedas entre as contas de uma mesma transação; a regra existe apenas no domínio.
- **Bordas numéricas e `null` não são validadas no domínio.** Soma em `long` sem `Math.addExact`
  permite overflow que "fecha" uma transação desbalanceada; `direction = null` em `Entry` é
  aceito e contado como crédito; `Entry.id` repetido dentro da transação não é checado.
- **Sem estorno.** Não há operação de reversal nem vínculo entre um lançamento e seu original.
- **`idempotency_key` é global e sem escopo.** Não há separação por cliente/conta nem limite de
  tamanho; duas origens que usem a mesma chave colidem.
- **`GET /accounts` pagina por `OFFSET`.** Adequado à tabela de contas, que muda raramente:
  uma conta criada no meio da navegação desloca a janela por um item. O extrato usa keyset
  justamente porque muda o tempo todo.
- **`GET /transactions?accountId=` filtra, mas a coluna de data é desnormalizada.** `entry`
  carrega `occurred_at` copiado da transação, e um trigger do banco mantém a cópia em
  sincronia. Sem isso o filtro custava 86 ms em 20 mil transações, porque a ordenação vive em
  `transaction` e o filtro em `entry`, e nenhum índice serve às duas. O custo aceito é o dado
  duplicado — pago uma vez, na escrita, em troca de leitura de página (0,24 ms).
- **`GET /transactions` não tem `total`.** Numa lista por keyset o fim é sinalizado por
  `nextCursor` ausente; contar o histórico inteiro a cada página anularia o ganho de paginar.
  `GET /accounts` tem `total` porque contar contas é barato — a assimetria é decisão.
- **Autenticação mínima, de demo.** HTTP Basic com **um usuário em memória** protege a porta,
  mas não há cadastro, papéis, dono de conta nem escopo por cliente: qualquer portador da
  credencial da demo lê e escreve em todo o razão. Não substitui autenticação de produção.
- **A listagem de contas custa uma query a mais.** `GET /accounts` faz página + `COUNT` +
  agregação de saldo da página (3 queries, constante no tamanho da página — não 1+N). A
  agregação é sobre a página, não sobre a tabela, mas ainda é trabalho proporcional ao número de
  lançamentos das contas listadas: um plano de contas com histórico muito grande pagaria isso
  a cada leitura. Se virar problema, o caminho é materializar o saldo — decisão que este projeto
  recusa hoje de propósito.
- **Leitura header + entries em dois statements.** `findById`/`findByIdempotencyKey` leem o
  cabeçalho e depois os lançamentos sem transação de leitura; uma escrita concorrente entre os
  dois pode produzir leitura inconsistente.
- **O modelo real funciona, mas continua opcional e fora da suíte.** `HttpAccountSuggester` só é
  criado com `LEDGERLENS_SUGGESTER_API_KEY`; sem chave vale o fake por palavras-chave. Foi
  exercitado à mão contra a API da Hive em 03/12/2026 (9 contas, 9 descrições), e os testes do
  adaptador usam um `HttpServer` local e JSON fixo: provam o protocolo, a tradução de falha e o
  parse, **não** a qualidade da sugestão nem o dialeto de cada provedor. Nenhum teste chama
  provedor externo — a suíte continua sem rede e sem chave.
- **A validação manual de 03/12/2026 não prova qualidade.** Foram 9 contas e 9 descrições, quase
  todas contendo o nome da própria conta ("supermercado" → `Mercado`, "padaria do Zé" →
  `Padaria`), então o caso fácil foi o que se testou; o corte de 30 candidatas nunca entrou em
  ação, porque 9 < 30; e a `confidence` é a que o modelo declarou, sem calibração contra acerto
  real. Repetir com plano de contas maior e descrições de extrato de verdade continua aberto.
- **A confiança de um modelo não é calibrada.** O fake devolve a fração de palavras do nome da
  conta presentes na descrição; um modelo devolve o que ele mesmo estimar. Nada garante que
  `0.9` signifique 90% de acerto, e o limiar `0.5` continua sendo um número escolhido, não
  medido — nem para o fake, nem para o modelo. Falta um conjunto de descrições com conta
  esperada para medir acerto.
- **O corte de candidatas é em memória.** `CandidateAccountSelector` recebe `findAll()` e
  entrega no máximo `ledgerlens.suggester.max-candidates` contas (default 30), com as que casam
  com a descrição primeiro. O prompt parou de crescer com a tabela, mas a **leitura** continua
  trazendo todas as contas a cada sugestão: o custo de banco ainda cresce, só o de token parou.
  Fechar isso é trocar o filtro em memória por `WHERE` no adaptador JDBC.
- **O seletor casa só pelo nome.** `Account` não tem campo de código, então o casamento considera
  apenas `name`, com palavra inteira e no mínimo 3 letras (para "de"/"do" não promoverem conta).
  Sem casamento a lista é completada em ordem determinística em vez de esvaziar.
- **O fake não tem idioma.** Palavras-chave são casadas por igualdade exata após normalizar
  caixa e acento; não há stemming, plural nem sinônimo. "Mercados" não casa "Mercado".

## 7. Próximos passos

Somente o que está pendente, na ordem do plano:

A etapa do ledger está fechada. O que resta, fora deste escopo:

1. **Rate limit, limite de gasto e autenticação antes de expor o endpoint.** O modelo real está
   ligado e o prompt já está cortado em 30 contas, mas o endpoint de sugestão não tem autenticação
   nem limite: chamá-lo em laço custa token a cada requisição. Isso só vira bloqueante se o
   endpoint for exposto além do seu ambiente.
2. **Filtro de candidatas no banco.** O corte hoje é em memória sobre `findAll()`; mover para
   `WHERE` no adaptador JDBC é o que para de trazer a tabela inteira a cada sugestão.
3. **Repetir a validação do provedor real com mais rigor** — plano de contas maior (para o corte
   de 30 entrar em ação) e descrições de extrato real (sem o nome da conta embutido), idealmente
   atrás de flag na suíte. A validação de 03/12/2026 é um smoke test, não uma medição.
4. **Calibrar o limiar de `0.5`** com um conjunto de descrições e conta esperada. O limiar foi
   mantido em `0.5` por decisão de 03/12/2026, mas continua escolhido, não medido.
5. **Auth e rate limit** antes de expor o endpoint — ver item 1.
6. **Autenticação e escopo por cliente** — hoje qualquer um que alcance a porta escreve no razão.
7. **Correções de integridade** (PRs separados): imutabilidade no banco, validação de moeda no
   schema, bordas de `long`/`null` no domínio, escopo da chave de idempotência.
8. **`Entry.id` repetido dentro da transação** não é rejeitado — dívida conhecida, registrada em
   [`docs/STATUS.md`](docs/STATUS.md).
9. **Documentar a proteção de branch** no GitHub (o `README` não cobre regras de merge).
