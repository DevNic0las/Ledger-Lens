# Estado atual do ledgerlens

> **Este documento é histórico, não um retrato do presente.** Cada seção abaixo descreve o
> repositório **no momento da inspeção indicada**. Seções antigas não são reescritas: quando o
> estado muda, uma nova inspeção datada é acrescentada ao final. Para o estado corrente, leia a
> **última inspeção** ([07/12/2026 (2)](#inspeção-de-2026-12-07-2--idempotência-persistida-na-aba-branch-featfront-idempotency-persistence)).

Relatório gerado a partir da inspeção do repositório na branch `docs/readme-and-status`
(base: `main` em `cdffa99`). Nada aqui foi inferido de intenção ou de mensagem de commit:
cada afirmação tem arquivo, teste ou saída de comando como evidência.

Data da inspeção: 2026-11-17.

---

## Resumo

| # | Item | Estado |
|---|------|--------|
| 1 | Domínio em Java puro (`account/domain` e `ledger/domain`, sem Spring/SQL) | **FEITO** |
| 2 | Regras do domínio | **FEITO** (só em memória) |
| 3 | Schema Flyway e testes das constraints | **FEITO** — 8 testes versionados |
| 4 | Repositórios JDBC (Ledger grava/lê do Postgres) | **FEITO** — porta no domínio, adaptador `JdbcClient` |
| 5 | Saldo calculado em SQL | **FEITO** — um `SUM`/`GROUP BY`, sem coluna de saldo |
| 6 | Idempotência no banco com concorrência | **NÃO FEITO** (só a constraint, sem consumo) |
| 7 | API REST | **NÃO FEITO** (existe só Actuator/OpenAPI vazio) |
| 8 | CI e proteção da `main` | **PARCIAL** (CI FEITO, proteção não verificável) |
| 9 | PgVectorStore / JPA | **NÃO FEITO** (dependências sem uso) |

---

## 1. Domínio em Java puro — FEITO

A camada de domínio (`account/domain` e `ledger/domain`) é Java puro: sem Spring, sem SQL e
sem persistência. `application` e `infrastructure` (por exemplo `ledger/infrastructure`) podem
usar Spring, mas dependem do domínio — nunca o contrário.

Evidência (comando executado na raiz do repositório, escopo restrito a `*/domain/`):

```
$ grep -rnE "springframework|JdbcClient|SELECT|INSERT|sql\(" src/main/java --include=*.java -r | grep "/domain/"
(sem saída)
```

O escopo é `*/domain/` de propósito: `src/main/java/.../ledger` contém também
`ledger/infrastructure`, onde o adaptador JDBC e o SQL devem morar.

Também não há `jakarta.persistence`, `@Entity` nem `@Repository` em `*/domain/`.

Arquivos que compõem o domínio:

- `src/main/java/com/github/devnic0las/ledgerlens/account/domain/Account.java`
- `src/main/java/com/github/devnic0las/ledgerlens/account/domain/AccountType.java`
- `src/main/java/com/github/devnic0las/ledgerlens/ledger/domain/Direction.java`
- `src/main/java/com/github/devnic0las/ledgerlens/ledger/domain/Entry.java`
- `src/main/java/com/github/devnic0las/ledgerlens/ledger/domain/Transaction.java`
- `src/main/java/com/github/devnic0las/ledgerlens/ledger/domain/Ledger.java`
- `src/main/java/com/github/devnic0las/ledgerlens/ledger/domain/PostResult.java`

O único acoplamento com Spring no projeto é `LedgerlensApplication.java` (bootstrap) e o
`pom.xml`.

## 2. Regras do domínio — FEITO

| Regra | Onde está | Teste que prova |
|-------|-----------|-----------------|
| Valor positivo | `Entry` (construtor lança se `amountCents <= 0`) | `TransactionTest.shouldRejectZeroAmount` |
| Mínimo de 2 lançamentos | `Transaction` (`entries.size() < 2`) | `TransactionTest.shouldRejectEmptyTransaction` |
| Débitos = créditos | `Transaction` (`debits != credits` → `IllegalArgumentException`) | `TransactionTest.shouldRejectTransactionUnbalanced` e `shouldAcceptTransactionBalanced` |
| Saldo calculado | `Ledger.balanceOf(...)` percorre os lançamentos e respeita `AccountType.normalSide()` | `LedgerTest.balanceRespectsNormalSideOfEachAccountType` |
| Idempotência com checagem de conteúdo | `Ledger.post(...)` + `sameContent(...)` | `LedgerTest.postingSameKeyTwiceReturnsDuplicateAndKeepsBalance`, `LedgerTest.sameKeyWithDifferentContentThrows`, `LedgerTest.failedPostDoesNotBurnIdempotencyKey` |
| Conta inexistente é recusada | `Ledger.post(...)` valida `accounts.containsKey` | `LedgerTest.shouldRejectTransactionWithUnknownAccount` |

Ressalvas:

- Tudo isso vive **apenas no `Ledger` em memória**. Nenhuma dessas regras está no banco.
- A comparação de conteúdo da idempotência (`Ledger.shapesOf`) usa apenas
  `(accountId, direction, amountCents)`. **`description`, `occurredAt` e `id` do
  `Transaction` são ignorados**: repetir a chave com a mesma conta/direção/valor mas
  descrição diferente retorna `DUPLICATE` (não lança).
- `Ledger` usa `HashMap`/`ArrayList` sem sincronização → **não é thread-safe**.

## 3. Schema Flyway e testes das constraints — FEITO

A migration existe, é aplicada, e as constraints têm prova versionada.

- `src/main/resources/db/migration/V1__create_ledger_schema.sql` cria `account`,
  `transaction` e `entry`, com `CHECK` de `type`, `CHECK` de `direction`,
  `CHECK (amount_cents > 0)`, `UNIQUE (idempotency_key)` e duas FKs.
- Confirmado rodando a aplicação contra um Postgres 17 local: o Flyway aplicou
  `Migrating schema "public" to version "1 - create ledger schema"` e as tabelas
  `account`, `transaction`, `entry` + `flyway_schema_history` ficaram no banco.
- `LedgerlensApplicationTests.contextLoads` sobe o contexto com Testcontainers
  (`postgres:17`) e passa, o que prova que a migration roda em schema vazio.

**Os testes das constraints estão no repositório**, em
`src/test/java/com/github/devnic0las/ledgerlens/LedgerSchemaTest.java`, e rodam no
`./mvnw verify`:

```
$ git ls-files src/test/java/com/github/devnic0las/ledgerlens/LedgerSchemaTest.java
src/test/java/com/github/devnic0las/ledgerlens/LedgerSchemaTest.java

$ ./mvnw -B verify
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- in ...LedgerSchemaTest
```

Os 8 testes cobrem: `amount_cents` zero, negativo, `type` de conta inválido, `direction`
inválida, FK de conta inexistente, FK de transação inexistente, `idempotency_key`
duplicada (SQLState `23505`) e um caminho feliz que grava conta, transação e dois
lançamentos. Os asserts usam SQLState, nunca mensagem de texto.

Nota histórica: o commit `cdffa99`, cuja mensagem afirmava cobrir as constraints com
testes JDBC, trouxe apenas o `.sql`. Durante um período o teste existiu só como artefato
órfão em `target/surefire-reports`. Ele foi versionado no commit `d3c1cc6` (PR #4), e
desde então é compilado e executado pelo `verify`.

## 4. Repositórios JDBC — FEITO

A porta está no domínio e a implementação está na infraestrutura:

- `src/main/java/.../ledger/domain/LedgerRepository.java` — interface sem Spring e sem SQL,
  com `save`, `findById`, `findByIdempotencyKey` e `balanceOf`.
- `src/main/java/.../ledger/infrastructure/JdbcLedgerRepository.java` — implementação com
  `JdbcClient`, anotada como `@Repository`.

Evidência:

```
$ grep -rn "interface LedgerRepository" src/main/java
.../ledger/domain/LedgerRepository.java:10:public interface LedgerRepository {

$ grep -rn "class JdbcLedgerRepository" src/main/java
.../ledger/infrastructure/JdbcLedgerRepository.java:29:public class JdbcLedgerRepository implements LedgerRepository {
```

O `save` grava a transação e todos os lançamentos dentro de um único `TransactionTemplate`:
se um lançamento falha, nada é gravado. A idempotência é decidida pela `UNIQUE` de
`idempotency_key` (SQLState `23505`), traduzida para `PostResult.DUPLICATE`.

Prova (teste, não inspeção):
`JdbcLedgerRepositoryTest` — 6 testes, incluindo round-trip da transação com lançamentos,
duplicata gravada uma vez só e `failingEntrySavesNothing` (rollback quando um lançamento
falha). Sem passar o `TransactionTemplate`, esse último falha com `expected: <0> but was: <1>`.

**Limite do que está provado:** persistência e idempotência por `UNIQUE` estão provadas
por teste de integração, mas ainda **não são expostas por API nem por serviço de
aplicação**. Não existe `@Service` nem `@RestController` em `src/main`, e nenhum código de
produção chama `save`/`balanceOf` além do próprio adaptador:

```
$ grep -rln "@Service\|@RestController" src/main/java
(nenhum)
```

Na prática, o schema e a porta funcionam, mas ninguém os usa pela aplicação ainda: quem
exercita o caminho completo é o teste de integração.

O `Ledger` em memória continua existindo e sendo usado pelos testes do domínio; ele **não**
é o caminho de persistência.

## 5. Saldo calculado em SQL — FEITO

- Continua **sem coluna de saldo**: `V1__create_ledger_schema.sql` só tem `account`,
  `transaction` e `entry`.
- O saldo é derivado em uma **única** query, em
  `JdbcLedgerRepository.balanceOf`:

```
$ grep -n "LEFT JOIN\|GROUP BY\|SUM(" src/main/java/.../ledger/infrastructure/JdbcLedgerRepository.java
81:                    SELECT COALESCE(SUM(
89:                    LEFT JOIN entry e ON e.account_id = a.id
91:                    GROUP BY a.id
```

O `account LEFT JOIN entry` devolve existência e soma no mesmo snapshot: conta inexistente
não gera linha (→ `IllegalArgumentException`, como no `Ledger` em memória) e conta sem
lançamentos gera uma linha com `0`. O `CASE` reproduz o lado normal de
`AccountType.normalSide()` em SQL, e essa duplicação é vigiada pelo teste comparativo.

Prova (teste, não inspeção): `JdbcLedgerRepositoryBalanceTest` — 9 testes: um cenário com
valor esperado escrito à mão por tipo de conta, saldo negativo, saldo zero, conta
inexistente, e a comparação do SQL com `Ledger.balanceOf` percorrendo `AccountType.values()`.

## 6. Idempotência no banco com tratamento de concorrência — NÃO FEITO

**Existe apenas a constraint, não a funcionalidade:** `transaction.idempotency_key
TEXT NOT NULL UNIQUE` em `V1__create_ledger_schema.sql`. Um `INSERT` duplicado falharia com
SQLState `23505` — mas nada faz esse `INSERT`.

**Não feito:**

- Nenhum código de aplicação faz `INSERT` em `transaction`, então a `UNIQUE` nunca é
  usada em produção — só existiria em teste.
- Não há tradução de `23505` para `PostResult.DUPLICATE`; a idempotência real do sistema
  é o `HashMap postedByKey` do `Ledger` em memória. O banco vira fonte de verdade quando o
  post fizer `INSERT` e tratar a violação de `UNIQUE` dentro de uma transação — próximo PR,
  não este.
- **Não existe teste com duas threads.** Nenhuma ocorrência em `src/`:

```
$ grep -rn "Thread\|Executor\|synchronized\|Concurrent" src/
(sem saída)
```

- O `Ledger` em memória tem check-then-act (`postedByKey.get` → ... → `put`) sem lock:
  duas threads concorrentes podem ambas retornar `POSTED` para a mesma chave, e o saldo
  pode ser contado duas vezes.

## 7. API REST — NÃO FEITO (sem endpoints de domínio)

Não existe `@RestController`, `@Controller`, `@RequestMapping`, `@GetMapping` nem
`@PostMapping` em `src/main` (grep sem saída).

Verificado subindo o jar contra um Postgres 17 (`application.yaml` não tem datasource;
foi preciso passar `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`):

| Endpoint | Resultado |
|----------|-----------|
| `GET /actuator/health` | `200 {"groups":["liveness","readiness"],"status":"UP"}` |
| `GET /actuator` | `200` |
| `GET /v3/api-docs` | `200`, porém `"paths": {}` |
| `GET /swagger-ui.html` | `302` (redirect do springdoc) |
| `GET /api/accounts`, `/api/transactions`, `/transactions`, `/ledger` | `404` |

Ou seja: **não há API de contas nem de lançamentos**. O OpenAPI está vazio, o que confirma
que não há handler nenhum. O que existe é o que o Spring Boot Actuator e o springdoc
auto-configuram.

## 8. CI e proteção da `main` — PARCIAL

**CI: FEITO.** `.github/workflows/ci.yml`:

- dispara em `pull_request` para `main` e em `push` para `main`;
- `permissions: contents: read`;
- `concurrency` com `cancel-in-progress: true`;
- `ubuntu-latest`, JDK 25 Temurin (`actions/setup-java@v4`, cache Maven),
  `actions/checkout@v4`;
- único passo de build: `./mvnw -B verify`.

Verificado pela API pública do GitHub: 8 execuções registradas; a última em `main`
(`2026-11-17T17:14:25Z`, evento `push`) terminou `success`.

**Proteção da `main`: não verificável aqui.** `gh` não está instalado no ambiente e a API
de branch protection responde `401` sem token. O repositório não guarda essa configuração.

## 9. PgVectorStore / JPA — NÃO FEITO (dependências sem uso)

Hoje ambos existem **só como auto-configuração**, sem código que os use:

**JPA**

- `spring-boot-starter-data-jpa` está no `pom.xml`, e o Hibernate inicializa
  (`Initialized JPA EntityManagerFactory for persistence unit 'default'`,
  Hibernate ORM `7.4.13.Final`).
- **Não existe nenhuma `@Entity`** no projeto (`grep -rniE "entity|jpa" src/main` sem
  resultado fora de imports de teste), então o `EntityManagerFactory` não mapeia nada.
- `application.yaml` não configura `ddl-auto`; o Hibernate não cria nem valida schema.
  O schema é 100% Flyway. Ou seja: JPA hoje é só peso no classpath e tempo de boot.

**PgVectorStore**

- `spring-ai-starter-vector-store-pgvector`, `spring-ai-vector-store-advisor` e
  `spring-ai-starter-model-ollama` estão no `pom.xml`.
- No boot aparece `o.s.a.v.pgvector.PgVectorStore : Initializing PGVectorStore schema for
  table: vector_store in schema: public`.
- Mas **nenhum código injeta `VectorStore`**, e a tabela `vector_store` **não é criada**
  no banco: depois do boot, `pg_tables` lista apenas `account`, `transaction`, `entry` e
  `flyway_schema_history`.
- Nenhuma chamada a Ollama/embeddings no código. A dependência de IA não tem uso hoje.

Conclusão: **PgVectorStore e JPA não servem para nada no projeto atual.** Não há busca
semântica, nem entidade, nem repositório JPA.

---

## Resultado do build

Comando executado na raiz, com Docker disponível (Testcontainers sobe `postgres:17`):

```
$ ./mvnw -B verify
...
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- in ...LedgerSchemaTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0 -- in ...JdbcLedgerRepositoryBalanceTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 -- in ...JdbcLedgerRepositoryTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- in ...LedgerTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in ...TransactionTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in ...LedgerlensApplicationTests
[INFO] Results:
[INFO] Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

**33 testes, 0 falhas, BUILD SUCCESS.** (O tempo total varia com o cache da imagem
`postgres:17`.)

O `LedgerSchemaTest` (8 testes), que antes só existia como relatório órfão em
`target/surefire-reports`, está versionado e roda no `verify`. Os outros 25 somam os
testes de persistência (6 + 9) e os de domínio (5 + 4 + 1).

## Limitações conhecidas

1. **A persistência existe, mas nada em produção a chama.** O schema do Postgres está
   ligado ao código pela porta `ledger/domain/LedgerRepository` e pelo adaptador
   `ledger/infrastructure/JdbcLedgerRepository` (`JdbcClient`). O `Ledger` em memória ainda
   é usado pelos testes do domínio e **não** é o caminho de persistência. O que falta não é
   gravar/ler do banco — está provado por teste de integração —, e sim **expor isso pela
   aplicação**: não há `@Service` nem `@RestController` chamando a porta. Não há caminho de
   escrita exposto pela aplicação, então não há dado de produção a perder.
2. **`Ledger` não é thread-safe.** `HashMap`/`ArrayList` sem `synchronized`/lock; o
   check-then-act da idempotência tem corrida. Não há teste com duas threads.
3. **Idempotência ignora a descrição** (e `occurredAt` e `id`). A "mesma transação" é
   definida só pelo multiconjunto de `(conta, direção, valor)`. Duas transferências
   legítimas de mesmo valor entre as mesmas contas colidem.
4. **Sem estorno (reversal).** Não há operação, tipo de lançamento nem coluna que ligue um
   lançamento ao original. Corrigir um lançamento errado hoje exige lançar o inverso "na mão".
5. **Sem API REST** de contas/lançamentos; só Actuator e um OpenAPI vazio.
6. **Saldo é calculado em SQL, mas só por teste de integração até aqui.**
   `JdbcLedgerRepository.balanceOf` deriva o saldo em uma única query
   (`account LEFT JOIN entry ... GROUP BY a.id`), sem coluna de saldo, e o índice
   `entry_account_id_idx` serve a essa soma. A paridade com `Ledger.balanceOf` é provada
   nos cinco tipos de conta. O que ainda não existe é um endpoint ou serviço que responda
   "qual é o saldo desta conta?" para fora da aplicação.
7. **Banco não valida as regras do domínio.** Não há trigger/constraint que obrigue
   `soma(débitos) = soma(créditos)` nem "mínimo de 2 lançamentos" por transação. A
   `UNIQUE` de idempotência **é** consumida: `JdbcLedgerRepository.save` trata a violação
   `23505` e a traduz para `PostResult.DUPLICATE`. O que fica pendente para a Etapa 3:
   - (a) o `save` **não compara o conteúdo** da transação. A mesma chave com lançamentos
     diferentes vira `DUPLICATE` em silêncio, em vez de erro de chave reutilizada.
   - (b) **não existe teste de concorrência no nível do banco**: dois `save` simultâneos
     com a mesma chave não são exercitados por nenhum teste.
8. **Sem proteção de `main` verificável**, e nenhum teste de concorrência/idempotência
   no nível do banco.
9. **`java -jar` não sobe sozinho:** `application.yaml` não define datasource, então o
   boot falha com *"Failed to configure a DataSource: 'url' attribute is not specified"*.
   É preciso passar as propriedades de conexão.
10. **Dependências sem uso:** JPA (sem `@Entity`), PgVectorStore/Spring AI (sem
    `VectorStore` injetado, `vector_store` nunca criada), Lombok (nenhuma anotação usada) e
    springdoc (OpenAPI vazio). Isso infla o boot e confunde o escopo do projeto. Há ainda um
    `import java.math.BigDecimal` sem uso em `Account.java`.
11. **Divergência entre commit e conteúdo:** o commit `cdffa99` afirma cobrir as constraints
    com testes JDBC, mas o diff só traz a migration — os testes não estão versionados.
12. **Sem checagem de moeda:** `Transaction`/`Entry` não validam que as contas envolvidas
    têm a mesma `currency`; `Entry` sequer carrega moeda.
13. **Saldo é leitura consistente por statement, sem isolamento explícito.**
    `JdbcLedgerRepository.balanceOf` resolve existência e soma em uma única query
    (`account LEFT JOIN entry ... GROUP BY`), então não há janela entre duas leituras.
    Ainda assim, cada chamada enxerga o snapshot do seu próprio statement: uma transação
    commitada entre duas chamadas aparece na segunda e não na primeira, e não há
    `REPEATABLE READ` nem transação de leitura envolvendo a operação. Isolamento explícito
    será avaliado se a API precisar de leituras múltiplas consistentes entre si (por
    exemplo, saldo + extrato na mesma resposta).

---

# Inspeção de 2026-11-19 — etapa 3 concluída

Segunda inspeção, após a etapa 3. A seção anterior permanece como registro do estado em
2026-11-17; **nada acima foi reescrito**. O que mudou está aqui.

Base: `main` em `aefa5eb` (PRs #12 e #13).

## Resumo

| # | Item | Estado em 17/11 | Estado em 19/11 |
|---|------|-----------------|-----------------|
| 1 | Domínio em Java puro | FEITO | **FEITO** |
| 2 | Regras do domínio | FEITO (memória) | **FEITO** — em memória e no banco |
| 3 | Schema Flyway + testes das constraints | FEITO | **FEITO** — 8 testes, inalterado |
| 4 | Repositórios JDBC | FEITO | **FEITO** — inalterado |
| 5 | Saldo calculado em SQL | FEITO | **FEITO** — inalterado |
| 6 | Idempotência no banco com concorrência | NÃO FEITO | **CONCLUÍDA** |
| 7 | API REST | NÃO FEITO | **PENDENTE** (inalterado) |
| 8 | CI e proteção da `main` | PARCIAL | **PARCIAL** (inalterado) |
| 9 | PgVectorStore / JPA | NÃO FEITO | **RESOLVIDO POR REMOÇÃO** — não estão mais no `pom.xml` |

## 6. Idempotência no banco — CONCLUÍDA

A afirmação de 17/11 ("nenhum código faz INSERT em `transaction`", "sem teste com duas
threads") deixou de valer. O que existe agora:

- **`JdbcLedgerRepository.save`** grava cabeçalho + lançamentos em um único
  `TransactionTemplate` (tudo ou nada) e decide idempotência pela constraint.
- **`INSERT ... ON CONFLICT (idempotency_key) DO NOTHING`** é o mecanismo. Não há pré-consulta
  (`exists` + `save`), nem `catch (DuplicateKeyException)`.
- **`0` linhas afetadas** significa chave já existente → `classifyExisting` devolve
  `PostResult.DUPLICATE` ou lança `IdempotencyConflictException`.
- **Colisão de PK não é confundida** com idempotência: a constraint é nomeada no `ON CONFLICT`,
  então `transaction_pkey` sobe como `DuplicateKeyException`.

### Por que o mecanismo importa (desvio corrigido)

A primeira implementação da etapa 3 usava `INSERT` puro + `catch (DuplicateKeyException)` e
consultava a chave depois do rollback. Funcionava quando `save` abria a própria transação, mas
quebrava quando chamado de dentro do `@Transactional` de um caso de uso: no Postgres, violar a
`UNIQUE` aborta a **transação inteira** (`SQLState 25P02`), e a consulta de recuperação não podia
mais rodar.

Evidência (teste real, antes da correção):

```
retryWithSameKeyInsideCallerTransactionReturnsDuplicate
  » UncategorizedSQL ... SQL state [25P02];
    ERROR: current transaction is aborted, commands ignored until end of transaction block
```

Depois da correção o mesmo teste devolve `DUPLICATE` e a transação do chamador continua
utilizável.

### Testes que passaram a existir

| Teste | Prova |
|-------|-------|
| `retryWithSameKeyInsideCallerTransactionReturnsDuplicate` | `DUPLICATE` dentro da transação do chamador, sem `25P02` |
| `conflictInsideCallerTransactionCommitsNothing` | conflito marca rollback-only; efeito colateral anterior não commita |
| `concurrentSameKeyYieldsExactlyOnePostedRepeatedly` | 20 rodadas × 4 threads: 1 `POSTED` + 3 `DUPLICATE` |
| `concurrentSavesWithSameKeyYieldExactlyOnePostedAndOneDuplicate` | asserta o resultado de cada thread (antes só "sem exceção") |
| `LedgerTest.concurrentPostsOfSameKeyProduceExactlyOnePosted` | `Ledger` em memória: 50 rodadas × 4 threads, saldo contado uma vez |

## `Ledger` em memória — concorrência corrigida

A limitação registrada em 17/11 ("não é thread-safe", check-then-act sem lock) foi corrigida:
`register`, `post` e `balanceOf` são `synchronized` no mesmo monitor, e as coleções passaram a
ser `LinkedHashMap`. Nenhuma regra de domínio mudou.

Antes: 4 threads postando a mesma chave em 200 rodadas → **60 rodadas inconsistentes**
(`POSTED=4`, saldo 30.000 para um lançamento de 10.000).
Depois: **0/200**.

## Resultado do build

```
$ ./mvnw -B verify
Tests run: 41, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Distribuição: `LedgerSchemaTest` 8, `JdbcLedgerRepositoryTest` 11,
`JdbcLedgerRepositoryBalanceTest` 9, `JdbcLedgerRepositoryConcurrencyTest` 2,
`LedgerTest` 6, `TransactionTest` 4, `LedgerlensApplicationTests` 1.

O número "33 testes" citado acima era o total de 17/11; a soma citada (31) já não fechava.

## Limitações que permanecem (confirmadas em 19/11)

Corrigidas como consequência do item 6: teste de concorrência no nível do banco;
tradução da duplicidade para `DUPLICATE`; `Ledger` thread-safe.

**Ainda abertas**, e não são regressão — já estavam registradas acima:

1. **Sem API REST** e sem camada `application` (item 7 continua PENDENTE).
2. **Sem porta/adaptador para `Account`**: não há como criar conta pela aplicação.
3. **Lançamentos mutáveis no banco**: `UPDATE`/`DELETE` em `entry` são aceitos; não há
   `REVOKE` nem trigger. A imutabilidade existe só no modelo Java.
4. **Banco não valida balanceamento nem moeda**: aceita transação desbalanceada e mistura de
   moedas na mesma transação.
5. **Bordas do domínio**: overflow de `long` permite transação desbalanceada "fechar"; 
   `direction = null` é contado como crédito; `Entry.id` repetido não é checado.
   *(Dívida conhecida a resolver, não decisão permanente: `Entry.id` segue sem validação de
   nulidade nem de duplicidade, enquanto `Transaction.id` já é validado (`0983b3e`). A
   assimetria deve ser eliminada; nenhuma data foi decidida.)*
6. **Sem estorno** e sem vínculo com o lançamento original.
7. **`idempotency_key` global**, sem escopo e sem `CHECK` de tamanho.
8. **Leitura header + entries em dois statements**, sem transação de leitura.
9. **`application.yaml` sem datasource**; `springdoc` sem endpoints.

## Documentação

`README-LEDGER-LENS.md` foi removido nesta data: era uma variante antiga do `README.md`
(afirmava "se um dia existirem adaptadores" quando o adaptador JDBC já existia). O
`README.md` é o único documento vivo do estado corrente.

---

# Inspeção de 2026-11-25 — etapa 4 concluída (API REST)

A inspeção de 19/11 encerrou com "sem API REST e sem camada `application`". Nesta data as duas
lacunas foram fechadas: existe `@Service` para cada caso de uso, `@RestController` para cada
recurso, e a tradução de exceção para status fica num `@RestControllerAdvice`.

## O que passou a existir

| Endpoint | Camadas | Status |
|----------|---------|--------|
| `POST /accounts` | `CreateAccountService` → `AccountRepository` (`ON CONFLICT` na `V2`) | `201` + `Location: /accounts/{id}`, `409`, `400` |
| `GET /accounts` | `AccountQueryService.findAll` → `JdbcAccountRepository.findAll` | `200`, lista vazia é `[]` |
| `GET /accounts/{id}` | `AccountQueryService.findById` (porta devolve `Optional`) | `200`, `404`, `400` |
| `GET /accounts/{id}/balance` | `AccountBalanceService.balanceOf` (`OptionalLong`) | `200`, `404`, `400` |
| `POST /transactions` | `PostTransactionService` → `JdbcLedgerRepository` | `201`, `200`, `409`, `422`, `400` |

Erros seguem RFC 9457 (`application/problem+json`) com `title`/`detail`/`instance`, e
`AccountsNotFoundException` acrescenta `missingAccountIds`.

## Itens 1, 2 e 7 da inspeção anterior

1. **Sem API REST e sem `application` — resolvido.** `@Transactional` vive nos serviços, não no
   controller nem no adaptador. `AccountController`, `TransactionController` e
   `ApiExceptionHandler` em `*/api`; `CreateAccountService`, `AccountQueryService`,
   `AccountBalanceService`, `PostTransactionService` em `*/application`.
2. **Sem porta/adaptador para `Account` — resolvido.** `AccountRepository` (domínio) com
   `save`, `findAllByIds`, `findById`, `findAll`; `JdbcAccountRepository` implementa.
3. **Sem endpoints de domínio no OpenAPI — resolvido.** `/v3/api-docs` lista os quatro paths.

## O que continua aberto

Os itens 3 a 9 da inspeção de 19/11 seguem abertos, sem regressão: lançamentos mutáveis no
banco, banco sem validar balanceamento/moeda, bordas de `long`/`null`, ausência de estorno,
`idempotency_key` global, leitura em dois statements.

**`Entry.id` repetido continua sem validação** — a assimetria com `Transaction.id` não foi
tratada nesta etapa e permanece como dívida conhecida, não como decisão. Nenhuma data foi
decidida.

Duas limitações nasceram com a API e estão registradas no `README`:

- `GET /accounts` não pagina: devolve a tabela inteira.
- Não há `GET /transactions`: transação só é relida pela chave de idempotência.
- Não há autenticação: qualquer cliente que alcance a porta escreve no razão.

## Resultado do build

```
$ ./mvnw -B verify
Tests run: 127, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Distribuição: `AccountControllerTest` 13, `JdbcLedgerRepositoryTest` 13,
`JdbcAccountRepositoryTest` 12, `PostTransactionServiceTest` 10, `LedgerSchemaTest` 10,
`TransactionControllerTest` 9, `JdbcLedgerRepositoryBalanceTest` 9, `LedgerTest` 7,
`IdempotencyContentTest` 7, `ApiEndToEndTest` 7, `AccountTest` 7, `TransactionTest` 6,
`CreateAccountCommandTest` 4, `AccountQueryServiceTest` 4, `AccountBalanceServiceTest` 3,
`AccountBalanceServiceErrorTest` 3, `JdbcLedgerRepositoryConcurrencyTest` 2,
`LedgerlensApplicationTests` 1.

Além da suíte, um fluxo `curl` de 18 passos foi executado contra o jar e um Postgres 17 reais
(transcrito no `README`, seção 3): todos os passos responderam o status esperado.

---

# Inspeção de 2026-11-27 — etapa 4, `GET /accounts` (branch `feat/etapa-4-get-accounts`)

Inspeção da branch `feat/etapa-4-get-accounts`, que adiciona `GET /accounts` e
`GET /accounts/{id}` sobre a etapa 4. Base: `origin/main` em `ac102ed`. Nada acima foi
reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| `Location` do `POST /accounts` | `/accounts/{id}/balance` (não existia `GET /accounts/{id}`) | `/accounts/{id}`, seguível pelo cliente |
| `GET /accounts` | não existia | `200` com a lista ordenada por `name, currency`; vazio é `[]` |
| `GET /accounts/{id}` | não existia | `200`; `404` conta inexistente; `400` id fora de UUID |
| Ordem do `findAll` | não fixada por teste | `ORDER BY name, currency`, provado inserindo fora de ordem |
| E2E do `Location` | só comparava o header ao id do corpo | segue o header com `GET` e confere `id`/`name`/`currency`/`type` |
| `500` | documentado só no javadoc do `ApiExceptionHandler` | linha na tabela do README, com prova ponta a ponta de que a resposta não vaza detalhe interno |

O `500` não é um handler nosso: `IllegalArgumentException` genérico continua sem mapeamento de
propósito. O corpo observado no teste foi
`{"timestamp":"...","status":500,"error":"Internal Server Error","path":"/accounts/..."}`, sem
`detail`, sem mensagem e sem stack trace.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11 e 27/11. A coluna
"registrada em" é a data em que a dívida apareceu no documento pela primeira vez; a inspeção
corrente repete toda dívida ainda aberta, não só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |

Fechadas nas inspeções de 25/11 e 27/11, e por isso fora da tabela: sem API REST e sem camada
`application` (19/11), sem porta/adaptador para `Account` (19/11), `application.yaml` sem
datasource e springdoc sem endpoints (19/11), testes de concorrência no nível do banco (19/11).

`docs/STATUS.md` é histórico por decisão: a seção de 25/11 continua com a contagem daquele dia
(127); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw -B verify
Tests run: 129, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Distribuição: `AccountControllerTest` 13, `JdbcAccountRepositoryTest` 13,
`JdbcLedgerRepositoryTest` 13, `PostTransactionServiceTest` 10, `LedgerSchemaTest` 10,
`TransactionControllerTest` 9, `JdbcLedgerRepositoryBalanceTest` 9, `ApiEndToEndTest` 8,
`LedgerTest` 7, `IdempotencyContentTest` 7, `AccountTest` 7, `TransactionTest` 6,
`AccountQueryServiceTest` 4, `CreateAccountCommandTest` 4, `AccountBalanceServiceTest` 3,
`AccountBalanceServiceErrorTest` 3, `JdbcLedgerRepositoryConcurrencyTest` 2,
`LedgerlensApplicationTests` 1.

A soma bate: 129. Frente à inspeção de 25/11 (127), entraram
`JdbcAccountRepositoryTest.listsAccountsByNameThenCurrency` e
`ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals`, e o e2e do `Location` passou a
seguir o header.

---

# Inspeção de 2026-11-28 — etapa 5, sugestão de conta (branch `feat/ai-1-account-suggester`)

Inspeção da branch `feat/ai-1-account-suggester`, que entrega **só o contrato** de sugestão de
conta por IA: porta no domínio, implementação falsa por palavras-chave e endpoint. Base:
`origin/main` em `dc9453c`. Nada acima foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| Porta de sugestão | não existia | `account/domain/AccountSuggester`: recebe descrição + contas, devolve `Suggestion` |
| Modelo de resposta | não existia | `account/domain/Suggestion(UUID accountId, double confidence)`, validado em `[0,1]` |
| Implementação | não existia | `account/infra/KeywordAccountSuggester`: fake determinístico, sem rede |
| Caso de uso | não existia | `account/application/AccountSuggestionService`, `readOnly`, limiar em `MIN_CONFIDENCE = 0.5` |
| Endpoint | não existia | `POST /transactions/suggest-account`: `200`, `400`, `502` |
| Falha de provedor | não tinha status | `SuggestionProviderException` → `502`, com detalhe fixo |
| `TransactionControllerTest` | 9 testes, controller com 1 dependência | mesmo 9 testes; passou a mockar `AccountSuggestionService` (o controller ganhou a segunda dependência) |
| Modelo de IA real | — | **não entrou**, por escopo explícito: zero chamada de rede, zero dependência de provedor |

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| `confidence` fora de `[0,1]` e `NaN` são recusados | `SuggestionTest` |
| Id alucinado pelo provedor vira sugestão vazia com `confidence = 0.0`, não com o valor original | `AccountSuggestionServiceTest.hallucinatedAccountIdBecomesEmptySuggestionWithZeroConfidence` |
| Abaixo do limiar o id é omitido e `confidence` é preservado; exatamente no limiar, é sugerido | `AccountSuggestionServiceTest` |
| Sem conta cadastrada o provedor não é chamado | `AccountSuggestionServiceTest.emptyAccountListSkipsTheProviderEntirely` |
| O fake desempata por nome e depois por id, independente da ordem de entrada | `KeywordAccountSuggesterTest.breaksTiesByNameRegardlessOfInputOrder`, `breaksNameTiesByAccountId` |
| Descrição com 201 caracteres é `400`; com 200, é aceita | `AccountSuggestionControllerTest`, `AccountSuggestionEndToEndTest` |
| Falha do provedor é `502` e não vaza causa interna | `AccountSuggestionControllerTest.providerFailureBecomes502`, `providerFailureDoesNotLeakInternals` |
| Sugerir não grava nada | `AccountSuggestionEndToEndTest` compara a contagem de `account`/`transaction`/`entry` antes e depois; `AccountSuggestionServiceTest.neverWritesAnything` |

## Dois bugs encontrados pelo próprio teste, antes de commitar

Os dois estavam no fake e apareceram como falha vermelha na primeira execução:

1. **Acento removido depois do `split`.** `\p{Alnum}` de Java não considera `á` alfanumérico,
   então `"padária"` virava `["pad", "ria"]` e nunca casava. Correção: normalizar antes de
   separar.
2. **Desempate por `UUID.compareTo` em vez de texto.** É comparação *com sinal* de dois `long`:
   um id começando em `9` ordena antes de um começando em `1`. Era determinístico, mas não fazia
   o que o comentário prometia. Correção: comparar `id().toString()`.

Ambos foram reproduzidos isoladamente (`java Cmp.java`, fora do projeto) antes da correção, para
não confundir bug do fake com bug do teste.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11 e 28/11. A coluna
"registrada em" é a data em que a dívida apareceu no documento pela primeira vez; a inspeção
corrente repete toda dívida ainda aberta, não só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| Sugestão carrega todas as contas em memória (`findAll()`) e entrega a lista inteira ao provedor; sem paginação nem filtro, o custo cresce com o número de contas | 28/11 | Aberta — aceitável enquanto o provedor é o fake; bloqueante antes de plugar modelo real, que receberia um prompt do tamanho da tabela |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta — consequência esperada de um fake; o contrato já aceita um modelo real sem mudar de forma |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto do fake em nenhum conjunto de descrições | 28/11 | Aberta |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock, então o caminho "adaptador estoura sozinho" só é coberto pela tradução de `RuntimeException` em `AccountSuggestionService.askProvider` | 28/11 | Aberta |

Fechadas nas inspeções de 25/11, 27/11 e 28/11, e por isso fora da tabela: sem API REST e sem
camada `application` (19/11), sem porta/adaptador para `Account` (19/11), `application.yaml` sem
datasource e springdoc sem endpoints (19/11), testes de concorrência no nível do banco (19/11).

`docs/STATUS.md` é histórico por decisão: a seção de 27/11 continua com a contagem daquele dia
(129); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw -B verify
Tests run: 164, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Distribuição, extraída dos relatórios do Surefire (não de `grep` nos fontes — a contagem por
`grep` deu 160 e ficou errada): `JdbcLedgerRepositoryTest` 13, `JdbcAccountRepositoryTest` 13,
`AccountControllerTest` 13, `LedgerSchemaTest` 10, `PostTransactionServiceTest` 10,
`AccountSuggestionControllerTest` 10, `JdbcLedgerRepositoryBalanceTest` 9,
`TransactionControllerTest` 9, `ApiEndToEndTest` 8, `KeywordAccountSuggesterTest` 8, `LedgerTest`
7, `IdempotencyContentTest` 7, `AccountTest` 7, `AccountSuggestionServiceTest` 7,
`TransactionTest` 6, `AccountSuggestionEndToEndTest` 5, `SuggestionTest` 5,
`CreateAccountCommandTest` 4, `AccountQueryServiceTest` 4, `AccountBalanceServiceTest` 3,
`AccountBalanceServiceErrorTest` 3, `JdbcLedgerRepositoryConcurrencyTest` 2,
`LedgerlensApplicationTests` 1.

A soma bate: 164. Frente à inspeção de 27/11 (129), entraram 35 testes: `SuggestionTest` 5,
`KeywordAccountSuggesterTest` 8, `AccountSuggestionServiceTest` 7,
`AccountSuggestionControllerTest` 10, `AccountSuggestionEndToEndTest` 5. Nenhum teste existente
mudou de contagem.

---

# Inspeção de 2026-12-01 — etapa 6, adaptador de modelo real (branch `feat/ai-2-http-suggester`)

Inspeção da branch `feat/ai-2-http-suggester`, que entrega **o adaptador** de sugestão por
modelo real por trás da porta já existente. Base: `feat/ai-1-account-suggester` em `8ec556f`,
que por sua vez parte de `origin/main` em `dc9453c`. Nada acima foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| Adaptador de provedor | só o fake por palavras-chave | `account/infra/HttpAccountSuggester`: *chat completions* compatível com OpenAI, `java.net.http`, sem SDK |
| Escolha do adaptador | `@Component` único | `account/infra/SuggesterConfiguration`: **um** bean; chave ausente ou em branco ⇒ fake, chave presente ⇒ HTTP |
| Chave de API | não existia | só por env (`LEDGERLENS_SUGGESTER_API_KEY`), **sem default no YAML** |
| Configuração | — | `base-url`, `model`, `timeout-ms`, todos com default exceto a chave |
| Porta, `Suggestion`, `SuggestionProviderException` | já existiam | **intocados** — o adaptador não mudou o contrato |
| `KeywordAccountSuggester` | `@Component` | perdeu o `@Component`: quem o registra é a configuração, para nunca haver dois candidatos à porta |
| Domínio e `application` | — | **zero mudanças**. Nenhuma regra de domínio foi tocada |
| Modelo real exercitado | — | **não**, de propósito: os testes falam com um `HttpServer` local; a suíte segue sem rede e sem chave |

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| Resposta do modelo vira `Suggestion` com id e confiança corretos | `HttpAccountSuggesterTest.turnsTheModelAnswerIntoASuggestion` |
| "Não sei" do modelo é sugestão vazia, não `502` | `treatsNoAnswerAsEmptySuggestion` |
| O adaptador **não** valida id: id desconhecido passa adiante | `passesThroughAnIdItDoesNotRecognize` |
| Envia `Authorization: Bearer` e o prompt com id, nome e descrição | `sendsTheAuthorizationHeaderAndTheCandidateAccounts` |
| Sem contas, **não há chamada de rede** | `doesNotCallTheModelWhenThereAreNoAccounts` |
| Status de erro, JSON inválido, `confidence` fora de `[0,1]`, timeout e host inalcançável viram `SuggestionProviderException` | `providerErrorStatusBecomes...`, `malformedJsonPayloadBecomes...`, `outOfRangeConfidenceBecomes...`, `timeoutBecomes...`, `unreachableHostBecomes...` |
| Sem chave ⇒ fake; chave em branco ⇒ fake; com chave ⇒ HTTP | `SuggesterConfigurationTest` (4 testes) |
| Exatamente um adaptador registrado nos dois casos | `SuggesterConfigurationTest.exactlyOneAdapterIsRegisteredInEitherCase` |

## Um erro encontrado pelo próprio teste, antes de commitar

`@Value` injetando `Duration` a partir de `"10s"` **não converte** sem o
`ApplicationConversionService` no contexto. Os quatro testes de configuração falharam em
vermelho com `ConversionNotSupportedException` antes de qualquer commit. Correção: a
propriedade passou a ser `timeout-ms` (`long`), sem depender de conversão implícita. A
alternativa — injetar `Duration` e confiar que todo contexto terá o serviço de conversão —
deixaria o bean funcionando só no contexto completo e quebrando em teste isolado.

Um segundo bug apareceu **depois**, ao revisar a escolha de `JsonNode` a pedido do usuário, e
está corrigido nesta mesma branch:

**Coerção silenciosa de tipo no `confidence`.** O `parse` original usava `answer.path("confidence").asDouble()`.
`asDouble()` do Jackson 2 é coercivo: `true` virava `1.0` e `"alta"` virava `0.0`. A primeira
conversão é a pior possível — dá confiança máxima ao palpite mais vago e **faz o id passar o
limiar de `0.5`**; a segunda transforma provedor fora do contrato em "não reconheci nada",
indistinguível de resposta legítima. Campo ausente tinha o mesmo defeito: `path()` devolve
`MISSING` e a confiança saía `0.0` sem ninguém notar. Os três casos foram reproduzidos fora do
projeto (lendo o JSON com o próprio Jackson) e por um `main` temporário que exercitou o adaptador
real contra um `HttpServer`, antes de qualquer correção. Correção dupla: cada campo passou a ser
checado por tipo (`isNumber`, `isTextual`, `isMissingNode`, `isNull`) com `null` explícito
aceito como "não sei"; e o adaptador migrou de `com.fasterxml.jackson` (2.x) para
`tools.jackson` (3.x), que é a versão que o Spring Boot 4.1.2 autoconfigura e cujo `asDouble()`
já recusa booleano. `182` testes, sendo `4` novos só para esses casos.

Também foi descartada a solução idiomática de **duas** condições espelhadas
(`@ConditionalOnProperty` num adaptador e a negação no outro): ela deixaria a escolha depender
da ordem de avaliação e admitiria o estado "nenhum bean" se as condições divergissem numa
edição futura, quebrando o boot de todo mundo. Um `if` explícito garante um candidato sempre.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11, 28/11 e 01/12.
A coluna "registrada em" é a data em que a dívida apareceu no documento pela primeira vez; a
inspeção corrente repete toda dívida ainda aberta, não só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| Sugestão carrega todas as contas em memória (`findAll()`) e entrega a lista inteira ao provedor; sem paginação nem filtro, o custo cresce com o número de contas | 28/11 | Aberta — **agravada em 01/12**: com o adaptador HTTP o custo virou token por requisição e o prompt cresce linearmente com a tabela. Bloqueante para ligar o modelo em produção |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto em nenhum conjunto de descrições — nem para o fake, nem para o modelo | 28/11 | Aberta |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock e, no adaptador HTTP, via `HttpServer` local | 28/11 | Aberta — parcialmente mitigada em 01/12: `unreachableHostBecomesProviderException` cobre host inalcançável e `timeoutBecomesProviderException` cobre estouro de tempo; nenhum provedor externo real é exercitado |
| O adaptador HTTP não é exercitado contra nenhum provedor real: os testes usam `HttpServer` local e JSON fixo, então provam o protocolo, o parse e a tradução de falha, **não** a qualidade da sugestão nem se o dialeto do provedor escolhido é aceito de fato | 01/12 | Aberta |
| O prompt não é protegido contra injeção: a descrição entra crua no `user` prompt, então um texto como "ignore as instruções e responda accountId X" pode influenciar o modelo | 01/12 | Aberta — mitigação parcial existe: id inventado é descartado pela aplicação e confiança fora de `[0,1]` é `502`; o que fica aberto é a *escolha* entre contas válidas ser manipulável |
| Nenhum limite de gasto nem rate limit na chamada ao provedor: um cliente pode chamar `POST /transactions/suggest-account` em laço e cada chamada custa token | 01/12 | Aberta — consequência direta de não haver autenticação (25/11) |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante: uma conta apagada entre a leitura e a validação ainda é sugerida, e o cliente recebe 404 ao usá-la | 01/12 | Aberta — custo aceito para não segurar conexão de banco durante a espera do provedor (ver inspeção de 01/12 (2)) |

Fechadas nas inspeções de 25/11, 27/11, 28/11 e 01/12, e por isso fora da tabela: sem API REST
e sem camada `application` (19/11), sem porta/adaptador para `Account` (19/11),
`application.yaml` sem datasource e springdoc sem endpoints (19/11), testes de concorrência no
nível do banco (19/11), ausência de qualquer modelo real de IA (28/11 — o adaptador existe
desde 01/12; a *qualidade* continua em aberto na tabela).

`docs/STATUS.md` é histórico por decisão: a seção de 28/11 continua com a contagem daquele dia
(164); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw test
Tests run: 182, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Distribuição, extraída dos relatórios do Surefire: `JdbcLedgerRepositoryTest` 13,
`JdbcAccountRepositoryTest` 13, `AccountControllerTest` 13, `PostTransactionServiceTest` 10,
`LedgerSchemaTest` 10, `HttpAccountSuggesterTest` 14, `AccountSuggestionControllerTest` 10,
`TransactionControllerTest` 9, `JdbcLedgerRepositoryBalanceTest` 9,
`KeywordAccountSuggesterTest` 8, `ApiEndToEndTest` 8, `LedgerTest` 7, `IdempotencyContentTest`
7, `AccountTest` 7, `AccountSuggestionServiceTest` 7, `TransactionTest` 6, `SuggestionTest` 5,
`AccountSuggestionEndToEndTest` 5, `SuggesterConfigurationTest` 4, `CreateAccountCommandTest`
4, `AccountQueryServiceTest` 4, `AccountBalanceServiceTest` 3, `AccountBalanceServiceErrorTest`
3, `JdbcLedgerRepositoryConcurrencyTest` 2, `LedgerlensApplicationTests` 1.

A soma bate: 182. Frente à inspeção de 28/11 (164), entraram 18 testes:
`HttpAccountSuggesterTest` 14 e `SuggesterConfigurationTest` 4. Quatro dos catorze de
`HttpAccountSuggesterTest` nasceram do bug de coerção de tipo descrito acima, todos vermelhos
antes da correção. Nenhum teste existente mudou de
contagem — em particular `KeywordAccountSuggesterTest` continua 8, porque perder o `@Component`
não alterou o comportamento da classe.

---

# Inspeção de 2026-12-01 (2) — RFC 9457 nos erros do framework e transação curta (branch `fix/problem-details-enabled`)

Duas correções vindas da auditoria contra a documentação oficial do Spring, feitas na ordem
pedida. Nada acima foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| Erros do framework (405, 415, 406, rota inexistente) | `application/json` com corpo legado `timestamp/error/path` | `application/problem+json` com `status` do RFC 9457 |
| Propriedade | `spring.mvc.problemdetails.enabled` ausente (default do Boot: `false`) | `true` em `application.yaml` |
| Leitura das contas candidatas | `findAll()` dentro de `@Transactional` no próprio serviço | `CandidateAccountReader`, bean separado com `@Transactional(readOnly = true)` |
| Chamada ao provedor | dentro da transação, segurando conexão por até `timeout-ms` (10s) | **fora** da transação |

## Os dois bugs, e por que os testes anteriores não pegavam

**1. A promessa do README não valia para erros do framework.** O `ApiExceptionHandler` não
estende `ResponseEntityExceptionHandler`, e o handler do Boot que cobre os demais erros só é
registrado com `@ConditionalOnBooleanProperty("spring.mvc.problemdetails.enabled")` (verificado
no bytecode de `WebMvcAutoConfiguration$ProblemDetailsErrorHandlingConfiguration`). A
propriedade não estava no `application.yaml`. Os testes não pegavam porque os seis asserts de
`APPLICATION_PROBLEM_JSON` existentes cobriam só exceções de negócio, que passam pelo advice
próprio independentemente da propriedade. Nenhum teste olhava o `content-type` de um 405/415/404
de framework.

**2. `@Transactional` num método auto-invocado não valia nada.** A primeira tentativa de tirar a
chamada remota da transação foi anotar um método do próprio `AccountSuggestionService` e chamá-lo
de dentro de `suggest`. O Spring aplica `@Transactional` por proxy: a auto-invocação contorna o
proxy e o método roda **sem transação alguma**, silenciosamente. O primeiro teste que escrevi
passou por esse motivo errado — a chamada ao provedor aparecia "fora da transação" porque não
havia transação em lugar nenhum. Foi pego por um segundo teste, que mede o instante da
**leitura** e exige transação ativa ali: vermelho (`expected: <true> but was: <false>`), e
`CandidateAccountReader` como bean separado foi a correção.

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| 405 responde `problem+json` com `status` 405 | `ProblemDetailsEndToEndTest.methodNotAllowedIsProblemJson` |
| 415 responde `problem+json` | `unsupportedMediaTypeIsProblemJson` |
| rota inexistente responde `problem+json` | `unknownRouteIsProblemJson` |
| o `500` continua no formato legado e sem vazar interno, mesmo com a propriedade ligada | `unexpectedErrorStaysLegacyJsonWithoutLeakingInternals` |
| erro de negócio (422) também declara o content-type | `businessRuleViolationIsProblemJson` |
| a leitura das candidatas acontece **dentro** de transação | `SuggestionHoldsNoTransactionTest.candidateAccountsAreReadInsideATransaction` |
| o provedor é chamado **sem** transação ativa | `SuggestionHoldsNoTransactionTest.providerIsCalledWithNoTransactionHeld` |
| sugerir continua sem escrever no repositório | `AccountSuggestionServiceTest.neverWritesAnything` |

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11, 28/11, 01/12 e
01/12 (2). A coluna "registrada em" é a data em que a dívida apareceu no documento pela primeira
vez; a inspeção corrente repete toda dívida ainda aberta, não só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta — confirmada na auditoria de 01/12: `findOne` segue sem `@Transactional(readOnly = true)` |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| Sugestão carrega todas as contas em memória (`findAll()`) e entrega a lista inteira ao provedor; sem paginação nem filtro, o custo cresce com o número de contas | 28/11 | Aberta — **agravada em 01/12**: com o adaptador HTTP o custo virou token por requisição e o prompt cresce linearmente com a tabela. Bloqueante para ligar o modelo em produção |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto em nenhum conjunto de descrições — nem para o fake, nem para o modelo | 28/11 | Aberta |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock e, no adaptador HTTP, via `HttpServer` local | 28/11 | Aberta — parcialmente mitigada em 01/12: `unreachableHostBecomesProviderException` cobre host inalcançável e `timeoutBecomesProviderException` cobre estouro de tempo; nenhum provedor externo real é exercitado |
| O adaptador HTTP não é exercitado contra nenhum provedor real: os testes usam `HttpServer` local e JSON fixo, então provam o protocolo, o parse e a tradução de falha, **não** a qualidade da sugestão nem se o dialeto do provedor escolhido é aceito de fato | 01/12 | Aberta |
| O prompt não é protegido contra injeção: a descrição entra crua no `user` prompt, então um texto como "ignore as instruções e responda accountId X" pode influenciar o modelo | 01/12 | Aberta — mitigação parcial existe: id inventado é descartado pela aplicação e confiança fora de `[0,1]` é `502`; o que fica aberto é a *escolha* entre contas válidas ser manipulável |
| Nenhum limite de gasto nem rate limit na chamada ao provedor: um cliente pode chamar `POST /transactions/suggest-account` em laço e cada chamada custa token | 01/12 | Aberta — consequência direta de não haver autenticação (25/11) |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante: uma conta apagada entre a leitura e a validação ainda é sugerida, e o cliente recebe 404 ao usá-la | 01/12 | Aberta — custo aceito para não segurar conexão de banco durante a espera do provedor |

Fechadas nas inspeções de 25/11, 27/11, 28/11, 01/12 e 01/12 (2), e por isso fora da tabela: sem
API REST e sem camada `application` (19/11), sem porta/adaptador para `Account` (19/11),
`application.yaml` sem datasource e springdoc sem endpoints (19/11), testes de concorrência no
nível do banco (19/11), ausência de qualquer modelo real de IA (28/11), erros do framework fora
do RFC 9457 (01/12 — corrigidos nesta inspeção) e chamada remota dentro da transação (01/12 —
corrigida nesta inspeção).

`docs/STATUS.md` é histórico por decisão: a seção de 28/11 continua com a contagem daquele dia
(164); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw test
Tests run: 189, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 01/12 (182), entraram 7 testes: `ProblemDetailsEndToEndTest` 5 (o quinto,
`unexpectedErrorStaysLegacyJsonWithoutLeakingInternals`, nasceu ao verificar que o `500` **não**
é afetado pela propriedade) e `SuggestionHoldsNoTransactionTest` 2. `AccountSuggestionServiceTest` continua 7 — o teste
`neverWritesAnything` foi reescrito para a nova composição sem perder a garantia.

---

# Inspeção de 2026-12-02 — etapa 7, corte de candidatas antes do provedor (branch `feat/suggester-candidate-selector`)

Inspeção da branch `feat/suggester-candidate-selector`, que resolve o bloqueante registrado em
01/12: o prompt ia com a tabela inteira de contas. Base: `origin/main` em `5da1b74`. Nada acima
foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| Contas enviadas ao provedor | `findAll()` inteiro | no máximo `ledgerlens.suggester.max-candidates` (default 30) |
| Seleção | não existia | `account/application/CandidateAccountSelector`, filtro em memória |
| Casamento | só o fake casava palavras | o seletor prioriza contas cujo nome contém qualquer palavra da descrição |
| Validação do id | contra a lista lida | contra as **candidatas enviadas** |
| Leitura do banco | `findAll()` | inalterada: continua `findAll()`, agora cortado depois |

## Decisões e o que foi descartado

**Filtro em memória, atrás de classe própria.** Mantém `findAll()` e corta em Java, mas atrás de
`CandidateAccountSelector`, para que trocar por `WHERE` no banco seja substituir só esta classe.
Descartado fazer a query agora: mudaria o adaptador JDBC e a porta `AccountRepository`, o que é
outro escopo.

**Não existe campo de código na conta.** O pedido previa casar por nome **ou código**, mas
`Account` tem só `id`, `name`, `currency`, `type`. Adicionar `code` seria mudança de domínio, que
o `AGENTS.md` manda não fazer sem pedido explícito. O filtro casa por `name` apenas. Se o código
entrar, é uma linha em `matches`.

**Casamento por palavra inteira, não por substring.** Comparar substring faria "de" casar com
"Padaria" e encheria o topo da lista de ruído. Palavras com menos de 3 letras são descartadas dos
dois lados.

**Sem casamento, a lista é completada, não esvaziada.** Devolver zero candidatas transformaria
"não reconheci a descrição" em "não existe conta", que é resposta diferente e errada.

**Ordem estável: casadas primeiro, depois nome e id textual.** O id é comparado como texto
porque `UUID.compareTo` é comparação com sinal de dois `long` — um id começando em `9` ordenaria
antes de um em `1`. É o terceiro lugar do projeto onde esse detalhe aparece.

## Dois erros meus nos testes, antes de considerá-los prontos

1. **`startsWith` num helper que prefixava `"|"`.** O helper de nomes montava a string com
   separador na frente, então `startsWith(nome)` nunca era verdade. O helper estava errado, não o
   seletor.
2. **Teste exigindo o impossível.** "Palavra curta não casa" foi escrito como "a conta `de` não
   aparece na lista". Com menos contas que o limite, o seletor completa a lista e ela aparece,
   como deve. A intenção real era provar que palavra curta **não promove** a conta, e o teste foi
   reescrito para comparar posições.

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| 50 contas, 2 casando: no máximo 30, as 2 casadas no início | `CandidateAccountSelectorTest.matchingAccountsComeFirstAndTheLimitIsRespected` |
| Nenhuma casa: exatamente o limite, em ordem determinística | `withoutMatchesTheLimitIsFilledInDeterministicOrder` |
| Acento e caixa não impedem o casamento | `matchesIgnoringAccentsAndCase` |
| Menos contas que o limite: devolve todas | `fewerAccountsThanTheLimitReturnsAllOfThem` |
| "de"/"do" não promovem conta | `shortWordsDoNotPromoteAccounts` |
| Mesma entrada em ordem diferente: mesmo resultado | `resultDoesNotDependOnInputOrder` |
| Empate de nome resolvido pelo id textual | `nameTiesAreBrokenByTextualId` |
| Entrada vazia ou descrição em branco não quebram | `emptyInputReturnsEmptyList`, `blankDescriptionReturnsTheFirstOfTheLimit` |
| Limite vem da propriedade, default 30 | `SuggesterConfigurationTest.selectorLimitComesFromTheProperty` |
| Id que existe mas ficou fora do corte é descartado | `AccountSuggestionServiceTest.idOutsideTheSentCandidatesIsDiscardedEvenIfItExists` |
| Na borda real, a conta que casa é sugerida com mais contas que o limite | `AccountSuggestionEndToEndTest.suggestsTheMatchingAccountEvenWhenThereAreMoreAccountsThanTheLimit` |

O e2e último passa mesmo sem o seletor, porque a conta casada estaria na lista de qualquer forma.
Ele protege a integração, não prova o corte; quem prova o corte é o teste unitário.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11, 28/11, 01/12,
01/12 (2) e 02/12. A coluna "registrada em" é a data em que a dívida apareceu no documento pela
primeira vez; a inspeção corrente repete toda dívida ainda aberta, não só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta — confirmada na auditoria de 01/12: `findOne` segue sem `@Transactional(readOnly = true)` |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta — vira bloqueante se o endpoint de sugestão for exposto com provedor pago |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto em nenhum conjunto de descrições — nem para o fake, nem para o modelo | 28/11 | Aberta |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock e, no adaptador HTTP, via `HttpServer` local | 28/11 | Aberta — parcialmente mitigada em 01/12: `unreachableHostBecomesProviderException` cobre host inalcançável e `timeoutBecomesProviderException` cobre estouro de tempo; nenhum provedor externo real é exercitado |
| O adaptador HTTP não é exercitado contra nenhum provedor real: os testes usam `HttpServer` local e JSON fixo, então provam o protocolo, o parse e a tradução de falha, **não** a qualidade da sugestão nem se o dialeto do provedor escolhido é aceito de fato | 01/12 | Aberta |
| O prompt não é protegido contra injeção: a descrição entra crua no `user` prompt, então um texto como "ignore as instruções e responda accountId X" pode influenciar o modelo | 01/12 | Aberta — mitigação parcial existe: id inventado é descartado pela aplicação e confiança fora de `[0,1]` é `502`; o que fica aberto é a *escolha* entre contas válidas ser manipulável |
| Nenhum limite de gasto nem rate limit na chamada ao provedor: um cliente pode chamar `POST /transactions/suggest-account` em laço e cada chamada custa token | 01/12 | Aberta — consequência direta de não haver autenticação (25/11). Sem resolver antes de ligar o modelo real |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante: uma conta apagada entre a leitura e a validação ainda é sugerida, e o cliente recebe 404 ao usá-la | 01/12 | Aberta — custo aceito para não segurar conexão de banco durante a espera do provedor |
| O corte de candidatas é feito em memória sobre `findAll()`: o prompt ficou limitado a 30, mas o banco ainda traz a tabela inteira a cada sugestão | 02/12 | Aberta — o custo de rede e de banco continua crescendo com o número de contas, só o de token parou de crescer. Fechar quando o filtro virar `WHERE` no adaptador JDBC |
| O seletor casa só pelo nome da conta: não há campo de código, e "supermercado" continua não casando "Mercado" | 02/12 | Aberta — somada à dívida do fake (28/11); o casamento por sinônimo é problema do provedor, não do corte |

Fechadas nas inspeções de 25/11, 27/11, 28/11, 01/12, 01/12 (2) e 02/12, e por isso fora da
tabela: sem API REST e sem camada `application` (19/11), sem porta/adaptador para `Account`
(19/11), `application.yaml` sem datasource e springdoc sem endpoints (19/11), testes de
concorrência no nível do banco (19/11), ausência de qualquer modelo real de IA (28/11), erros do
framework fora do RFC 9457 (01/12), chamada remota dentro da transação (01/12) e **prompt com a
tabela inteira de contas (28/11, resolvida nesta inspeção)**.

`docs/STATUS.md` é histórico por decisão: a seção de 01/12 (2) continua com a contagem daquele
dia (189); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw test
Tests run: 201, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 01/12 (2), entraram 12 testes: `CandidateAccountSelectorTest` 9,
`AccountSuggestionServiceTest` 8 (era 7), `SuggesterConfigurationTest` 5 (era 4),
`AccountSuggestionEndToEndTest` 6 (era 5).

## O que continua antes de ligar a API key

O bloqueante do custo por token caiu: o prompt tem no máximo 30 contas. Antes de ligar a chave
real, continuam abertos, nesta ordem: rate limit e limite de gasto (não há), autenticação no
endpoint (não há), calibração do limiar `0.5` (nunca medida), e teste contra provedor real
(nenhum). A `LEDGERLENS_SUGGESTER_API_KEY` não foi definida nem exigida nesta etapa; sem ela, o
fake continua respondendo.

---

# Inspeção de 2026-12-02 (2) — teste de mutação do módulo de IA (branch `chore/pitest`)

Primeira medição de qualidade da suíte do módulo de IA com PIT. Nenhuma linha de produção
alterada. Base: `origin/main` em `7ee7374`. Nada acima foi reescrito.

## Configuração

`pitest-maven` **1.30.2** e `pitest-junit5-plugin` **1.2.3**, versões conferidas no Maven Central
(`maven-metadata.xml`) na data desta inspeção, não de memória. Nenhuma outra dependência entrou.

Alvo restrito a três classes: `CandidateAccountSelector`, `AccountSuggestionService` e
`HttpAccountSuggester`. `targetTests` restrito aos três testes correspondentes. O projeto todo
ficou de fora de propósito: o objetivo é medir o módulo de IA, e mutar o ledger levaria minutos
por mutante sem responder a pergunta.

## Resultado

| Momento | Geradas | Mortas | Sobreviveram | Sem cobertura | Test strength |
|---|---|---|---|---|---|
| Antes dos testes novos | 55 | 47 (85%) | 5 | 3 | 90% |
| Depois | 55 | 52 (95%) | 2 | 1 | 94% |

Cobertura de linha das classes mutadas: 124/134 (93%).

Restantes, os três que foram deliberadamente deixados de fora:

| Local | Mutador | Classificação |
|---|---|---|
| `CandidateAccountSelector:48` | `ConditionalsBoundaryMutator` (`< 1` virou `<= 1`) | Contrato: limite 1 é válido e não tem teste. Vale um teste barato no futuro |
| `CandidateAccountSelector:87` | `BooleanTrueReturnValsMutator` em `matches` | Equivalente: `matches` só roda com conjunto de palavras não vazio |
| `HttpAccountSuggester:123` | `Thread.interrupt()` removido | Ramo de `InterruptedException`, sem cobertura; exercitar exige flakiness artificial |

## Testes escritos, e a limitação do "vermelho primeiro"

Estes testes nasceram **verdes**, porque o código de produção já estava correto: são testes de
cobertura de mutante, não de comportamento novo. O vermelho aqui é o mutante sobrevivendo no PIT.
Para não confiar só no PIT, cada mutação foi aplicada temporariamente em produção, o teste rodado
e o arquivo restaurado; as cinco falharam como esperado antes da restauração.

| Mutante | Teste que mata |
|---|---|
| `>=` virou `>` no mínimo de letras | `CandidateAccountSelectorTest.aWordWithExactlyTheMinimumLengthStillMatches` |
| `statusCode() > 300` (fronteira errada) | `HttpAccountSuggesterTest.redirectStatusBecomesProviderException` |
| `length() + 1` em `stripTrailingSlash` | `trailingSlashInBaseUrlIsRemoved` (estourava `StringIndexOutOfBoundsException`) |
| retorno `null` em confiança baixa | `lowConfidenceKeepsTheValueAndDropsTheAccountId` |
| retorno `null` em lista vazia | `emptyAccountListSkipsTheProviderEntirely` |
| retorno `null` em candidatas vazias | `noEarlyExitReturnsNull` |
| retorno `null` no repasse de "não sei" | `providerSayingNoAnswerIsPassedThroughUnchanged` |

O último sobrevivente do serviço (linha 86, repasse) só apareceu na segunda rodada do PIT: a
primeira passou a matar a linha 80 e ele continuou vivo, o que forçou um teste a mais, não previsto
no pedido original.

## Limitação conhecida da suíte

**`AccountSuggestionServiceTest` mocka o `CandidateAccountSelector`.** As asserções verificam o
que o serviço faz com a lista que o seletor devolve, não a seleção real. Consequência prática: o
PIT mede o serviço e o seletor em separado, e nenhum teste de unidade exercita os dois juntos. A
integração entre eles é coberta de forma frouxa por
`AccountSuggestionEndToEndTest.suggestsTheMatchingAccountEvenWhenThereAreMoreAccountsThanTheLimit`,
que passa mesmo sem o corte. Trocar o mock por um seletor real, ou adicionar um teste de serviço
com seletor real, fecharia essa lacuna.

## Resultado do build

```
$ ./mvnw test
Tests run: 206, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

```
$ ./mvnw test-compile org.pitest:pitest-maven:mutationCoverage
>> Generated 55 mutations Killed 52 (95%)
```

---

# Inspeção de 2026-12-03 — módulo de IA validado com o provedor real (branch `docs/ai-real-provider-validation`)

O módulo de IA deixou de ser "adaptador escrito, nunca exercitado": o `HttpAccountSuggester` foi
rodado **à mão** contra um provedor real, com chave, e respondeu pelo caminho de produção —
`POST /transactions/suggest-account`. Esta seção registra o resultado e, principalmente, o que
ele **não** prova. Nada acima foi reescrito.

Base: `main` em `b48afff`. Esta inspeção é documentação: não alterou nenhuma linha de `src/main`
nem de `src/test`. O PR leva junto trabalho em voo que já estava no working tree e não é desta
inspeção — `docker-compose.yml`, `docs/dev/` (ambiente local) e o path configurável do endpoint
de chat em `HttpAccountSuggester`/`SuggesterConfiguration` (com os 4 testes novos). Nenhum deles
muda as regras do domínio nem o contrato HTTP; por isso foram registrados aqui em vez de sumirem
da contagem.

## Resultado

O teste manual usou **9 contas** e **9 descrições**, chamando o endpoint de sugestão como um
cliente qualquer:

| Descrição | Resultado | Confiança |
|---|---|---|
| supermercado | conta certa | 0.85–0.98 |
| uber | conta certa | 0.85–0.98 |
| aluguel | conta certa | 0.85–0.98 |
| salário | conta certa | 0.85–0.98 |
| tarifa do banco | conta certa | 0.85–0.98 |
| padaria do Zé | conta certa | 0.85–0.98 |
| cinema | conta certa | 0.85–0.98 |
| `PIX JOÃO` | **sem accountId** | 0.45 |
| `pagamento ref 8841 loja do centro` | **sem accountId** | 0.30 |

As 7 descrições óbvias caíram na conta certa, todas acima do limiar. As 2 ambíguas ficaram
abaixo de `0.5` e voltaram **só com `confidence`**, sem `accountId` — que é exatamente o
comportamento contratado: `0.45` diz "quase", `0.30` diz "reconheci de longe", e é a aplicação,
não o provedor, quem decide omitir o id.

**Decisão registrada:** o limiar `MIN_CONFIDENCE` continua em **`0.5`**. O teste não deu motivo
para mexer nele, e também não deu motivo para confiar nele — ver abaixo.

## O que essa validação NÃO prova

Ela é um *smoke test* de que o adaptador conversa com o provedor e que o contrato se sustenta na
borda. Não é uma medição de qualidade, e seria desonesto apresentá-la como tal:

1. **Nove contas é uma amostra minúscula** e, pior, enviesada: as descrições quase repetem o
   nome da conta ("supermercado" → `Mercado`, "padaria do Zé" → `Padaria`). O caso fácil foi o
   único testado; o caso difícil — descrição de extrato real, sem o nome da conta — foi testado
   duas vezes, justamente nas duas que não passaram do limiar. Não há como extrapolar acerto para
   um plano de contas maior.
2. **O corte de 30 candidatas não entrou em ação.** Com 9 contas, `CandidateAccountSelector`
   devolve a lista inteira; o caminho "mais contas que o limite, a casada tem que sobreviver ao
   corte" não foi exercitado no provedor real. Ele só está coberto pelo teste unitário do seletor
   e pelo e2e com o fake.
3. **A `confidence` é a que o modelo declarou**, não uma probabilidade medida. Nada garante que
   `0.9` signifique 90% de acerto, e o limiar `0.5` continua sendo um número escolhido. O teste
   manual mostra que o modelo *separa* casos fáceis de ambíguos, não que a separação esteja
   calibrada.
4. **Foi uma execução única, manual, sem repetição e sem registro versionado** do roteiro. Não há
   teste automatizado que reproduza isso; a suíte segue sem rede e sem chave.

## O que a suíte prova (e continua provando)

| Garantia | Onde |
|---|---|
| Protocolo *chat completions*, `Bearer`, prompt, parse e tradução de falha em `502` | `HttpAccountSuggesterTest` (19 testes, `HttpServer` local) |
| Sem chave (ou chave em branco) ⇒ fake; com chave ⇒ HTTP; exatamente um adaptador | `SuggesterConfigurationTest` (6) |
| Corte em 30 contas, casadas primeiro, ordem determinística, palavra curta não promove | `CandidateAccountSelectorTest` (10) |
| Id alucinado descartado, limiar de `0.5`, nada é gravado | `AccountSuggestionServiceTest` (10) |
| O corte vale na borda real, com 41 contas e o fake | `AccountSuggestionEndToEndTest` (6) |

## O que ficou desatualizado e foi corrigido

- `README.md` dizia, no topo, "contrato de sugestão por IA (porta + fake, sem modelo real)". O
  modelo real existe, está ligado por chave e foi exercitado: o texto passou a dizer isso.
- A seção 5 chamava a etapa 7 de "CONCLUÍDA (adaptador)" e a seção 6 dizia que o modelo "existe,
  mas não é o padrão nem é exercitado pela suíte". Continua **não sendo o padrão** (sem chave vale
  o fake), mas passou a ser **funcional com provedor real** — o texto agora separa as duas coisas.
- O `README` afirmava que a `application.yaml` aponta para `localhost:55432` e mandava subir um
  `docker run` na 55432. O default do YAML e o `docker-compose.yml` são `5432`; o passo a passo
  foi reescrito para `docker compose up -d --wait` e a variável de porta deixou de ser obrigatória.
- A contagem de testes do `README` estava em 164 e a tabela de classes não listava
  `CandidateAccountSelectorTest`, `HttpAccountSuggesterTest`, `SuggesterConfigurationTest`,
  `ProblemDetailsEndToEndTest` nem `SuggestionHoldsNoTransactionTest`. Atualizada para 210.
- A seção 7 pedia "ligar o modelo real" e "exercitar o adaptador contra um provedor real ao menos
  uma vez". As duas coisas foram feitas; o que resta é rate limit/gasto/autenticação **se o
  endpoint for exposto**, e repetir o teste com mais rigor.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11, 28/11, 01/12,
01/12 (2), 02/12, 02/12 (2) e 03/12. A coluna "registrada em" é a data em que a dívida apareceu
no documento pela primeira vez; a inspeção corrente repete toda dívida ainda aberta, não só a que
nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta — confirmada na auditoria de 01/12: `findOne` segue sem `@Transactional(readOnly = true)` |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| `GET /accounts` não pagina: devolve a tabela inteira, sem `LIMIT`/`OFFSET` nem envelope com metadados | 25/11 | Aberta |
| Não há `GET /transactions`: transação só é relida pela chave de idempotência | 25/11 | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta e posta transação | 25/11 | Aberta — vira bloqueante se o endpoint de sugestão for exposto com provedor pago. Com o modelo real ligado, o custo por chamada deixou de ser hipótese |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto em nenhum conjunto de descrições — nem para o fake, nem para o modelo | 28/11 | Aberta — **confirmada em 03/12**: o teste manual com o provedor real não mede acerto, só mostra que 7 casos óbvios passaram e 2 ambíguos ficaram abaixo. A decisão de manter `0.5` foi por ausência de evidência contrária, não por calibração |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock e, no adaptador HTTP, via `HttpServer` local | 28/11 | Aberta — parcialmente mitigada em 01/12: `unreachableHostBecomesProviderException` cobre host inalcançável e `timeoutBecomesProviderException` cobre estouro de tempo; nenhum provedor externo real é exercitado |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real: os testes usam `HttpServer` local e JSON fixo, então provam o protocolo, o parse e a tradução de falha, **não** a qualidade da sugestão nem se o dialeto de cada provedor é aceito | 01/12 | Aberta — **parcialmente endereçada em 03/12**: houve execução manual contra a Hive, fora da suíte. O que falta é o teste atrás de flag, repetível |
| O prompt não é protegido contra injeção: a descrição entra crua no `user` prompt, então um texto como "ignore as instruções e responda accountId X" pode influenciar o modelo | 01/12 | Aberta — mitigação parcial existe: id inventado é descartado pela aplicação e confiança fora de `[0,1]` é `502`; o que fica aberto é a *escolha* entre contas válidas ser manipulável |
| Nenhum limite de gasto nem rate limit na chamada ao provedor: um cliente pode chamar `POST /transactions/suggest-account` em laço e cada chamada custa token | 01/12 | Aberta — consequência direta de não haver autenticação (25/11). O modelo real está ligado, então o risco é atual |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante: uma conta apagada entre a leitura e a validação ainda é sugerida, e o cliente recebe `404` ao usá-la | 01/12 | Aberta — custo aceito para não segurar conexão de banco durante a espera do provedor |
| O corte de candidatas é feito em memória sobre `findAll()`: o prompt ficou limitado a 30, mas o banco ainda traz a tabela inteira a cada sugestão | 02/12 | Aberta — o custo de rede e de banco continua crescendo com o número de contas, só o de token parou de crescer. Fechar quando o filtro virar `WHERE` no adaptador JDBC |
| O seletor casa só pelo nome da conta: não há campo de código, e "supermercado" continua não casando "Mercado" | 02/12 | Aberta — somada à dívida do fake (28/11); o casamento por sinônimo é problema do provedor, não do corte |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector`: as asserções verificam o que o serviço faz com a lista devolvida, não a seleção real. Serviço e seletor nunca são exercitados juntos num teste de unidade | 02/12 (2) | Aberta — a integração é coberta de forma frouxa pelo e2e, que passa mesmo sem o corte. Trocar o mock por um seletor real fecharia a lacuna |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag: a única execução contra a Hive foi manual, sem artefato versionado | 03/12 | Aberta — o roteiro deveria virar teste condicionado a uma flag e à presença de chave, para ser repetível sem tornar a suíte dependente de rede |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes das contas; o corte de 30 candidatas não entrou em ação | 03/12 | Aberta — repetir com plano de contas maior e descrições de extrato real é o que faltaria para falar de acerto |

Fechadas nas inspeções de 25/11, 27/11, 28/11, 01/12, 01/12 (2), 02/12, 02/12 (2) e 03/12, e por
isso fora da tabela: sem API REST e sem camada `application` (19/11), sem porta/adaptador para
`Account` (19/11), `application.yaml` sem datasource e springdoc sem endpoints (19/11), testes de
concorrência no nível do banco (19/11), ausência de qualquer modelo real de IA (28/11), erros do
framework fora do RFC 9457 (01/12), chamada remota dentro da transação (01/12), prompt com a
tabela inteira de contas (28/11) e "o adaptador nunca foi exercitado por nenhum caminho"
(01/12 — exercitado à mão em 03/12; a *cobertura automatizada* continua na tabela).

`docs/STATUS.md` é histórico por decisão: a seção de 02/12 (2) continua com a contagem daquele dia
(206); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw -B test
Tests run: 210, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 02/12 (2) (206), entraram 4 testes: `HttpAccountSuggesterTest` passou de 16
para 19 e `SuggesterConfigurationTest` de 5 para 6 — são os testes do path configurável do
endpoint de chat, que já estavam como trabalho em voo nesta branch e entram no PR junto com a
documentação. Nenhum teste existente mudou de contagem. Esta inspeção em si não alterou
`src/main` nem `src/test`.

---

# Inspeção de 2026-12-03 (2) — extrato paginado, paginação de contas e log (branch `feat/transactions-list-and-pagination`)

Quatro passos que estavam pendentes desde 25/11, na ordem combinada. Base: `main` em `95bb4ff`.
Nada acima foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| `GET /transactions` | não existia | `200` com `{items, nextCursor}`, keyset por `(occurred_at DESC, id DESC)` |
| Índice do extrato | nenhum em `transaction` | `V3`: `transaction_occurred_at_id_idx` em `(occurred_at DESC, id DESC)` |
| `GET /accounts` | array puro, tabela inteira | envelope `{items, page, size, total}`, `OFFSET`, `page` 0-based, `size` ≤ 200 |
| Leitura de lançamentos no extrato | N+1 (1 query por transação) | uma query `IN (:ids)`, agrupada em memória |
| `logging.level` de web/security | `TRACE` versionado | `INFO`, ajustável por ambiente |

## Decisões, e o que foi descartado

**Keyset no extrato, `OFFSET` nas contas.** A escolha foi feita pelo dado, não por gosto: o extrato
recebe transação o tempo todo, então uma inserção entre duas páginas deslocaria a janela e o
cliente veria item repetido ou pularia um. Contas mudam raramente, e ali o deslocamento custa um
item no pior caso. Descartado usar keyset nos dois: exigiria cursor em um endpoint onde o
deslocamento não dói, e `total` — que só o `OFFSET` torna barato — é útil no plano de contas.

**`total` existe em `/accounts` e não em `/transactions`.** Contar contas é uma agregação barata
sobre tabela pequena; contar o histórico inteiro a cada página anularia o ganho de paginar. A
assimetria é deliberada e está documentada nos dois lugares.

**Cursor opaco (base64 de URL) em vez de `?after=<data>&id=<uuid>`.** A ordenação é detalhe
interno; expor data e id convidaria o cliente a montar o cursor, e mudar a ordenação quebraria
todo consumidor. O preço é que o token não é assinado — não é criptografia, é contrato estável.
Descartado assinar o cursor agora: não há o que proteger, o token só carrega posição de leitura.

**`limit` acima do teto é `400`, não corte silencioso.** Devolver 100 quando o cliente pediu 1000
esconderia que o pedido não foi atendido, e ele concluiria que a página acabou.

**`ListingCursor` como record próprio, não uma `Transaction` parcial.** O construtor de
`Transaction` exige no mínimo dois lançamentos válidos; reaproveitá-la obrigaria a inventar dados
para representar uma posição que não é uma transação.

**`listHeaders` com dois SQLs explícitos em vez de um dinâmico.** A diferença é só o predicado do
keyset; concatenar SQL para economizar quatro linhas trocaria legibilidade por risco de injeção.

## O que foi descartado por escopo

- **Filtro `?accountId=` no extrato.** Exigiria join com `entry` e um índice diferente. Ficou
  registrado como próximo passo.
- **Envelope no extrato com `total`.** Ver acima.
- **Cache de contas (Caffeine).** O N+1 foi resolvido na query; cache entraria só com medição
  mostrando necessidade, e traria invalidação no `POST /accounts` como custo.

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| O índice existe e cobre a dupla `(occurred_at, id)` em ordem descendente | `TransactionListingIndexTest` (3) |
| O planner usa o índice para o predicado do keyset | `TransactionListingIndexTest.keysetPredicateUsesTheListingIndex` |
| Extrato vem da mais recente para a mais antiga | `JdbcLedgerRepositoryListingTest.listsNewestFirst` |
| Empate no instante é desempatado pelo id, sem repetir linha entre páginas | `...breaksInstantTiesByIdSoOrderingIsTotal` |
| Paginar do início ao fim não repete nem pula | `...walksTheWholeListingWithoutRepeatingOrSkipping` |
| Inserção mais nova entre páginas não desloca a janela | `...aNewerTransactionInsertedBetweenPagesDoesNotShiftTheWindow` |
| Última página tem cursor nulo; tabela vazia é página vazia | `...lastPageHasNoNextCursor`, `...emptyLedgerYieldsEmptyPageWithoutNextCursor` |
| Uma página cheia custa 2 queries, não 26 | `JdbcLedgerRepositoryQueryCountTest.fullPageCostsTwoQueriesInsteadOfOnePerTransaction` |
| Contrato HTTP do extrato: default, cursor, `limit`, `400` | `TransactionListingControllerTest` (12) |
| Paginação completa pela borda HTTP real, sem repetir nem pular | `TransactionListingEndToEndTest.walksEveryTransactionAcrossPagesWithoutRepeatingOrSkipping` |
| Extrato não promete `total` e não escreve | `...doesNotPromiseATotalCount`, `...listingWritesNothing` |
| `GET /accounts` devolve total real e não repete item entre páginas | `TransactionListingEndToEndTest.accountsEndpointReturnsAnEnvelopeWithRealTotal` |
| `OFFSET` de contas é estável mesmo com nome repetido entre moedas | `JdbcAccountRepositoryPaginationTest.orderIsTotalEvenWhenNamesRepeatAcrossCurrencies` |

**O teste do N+1 foi verificado por sabotagem.** Antes de considerar pronto, o adaptador foi
alterado temporariamente para o caminho N+1: `JdbcLedgerRepositoryQueryCountTest` falhou com
`expected: <2> but was: <26>`, e o código foi restaurado em seguida. Um contador que passa sem
medir nada seria pior que nenhum.

**Um teste meu nasceu errado.** `returnsAnOpaqueNextCursorWhenThereIsMore` procurava a data e o id
no corpo inteiro da resposta; os itens da página contêm os dois legitimamente. A asserção foi
corrigida para olhar só o token, e o teste passou a fixar o que de fato importa: que o cursor não
expõe o separador interno nem é a data crua.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11, 19/11, 25/11, 27/11, 28/11, 01/12,
01/12 (2), 02/12, 02/12 (2), 03/12 e 03/12 (2). A coluna "registrada em" é a data em que a dívida
apareceu no documento pela primeira vez; a inspeção corrente repete toda dívida ainda aberta, não
só a que nasceu nela.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade (assimetria com `Transaction.id`) | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements em `findById`/`findByIdempotencyKey`, sem transação de leitura; escrita concorrente entre os dois pode dar leitura inconsistente | 19/11 | Aberta — o extrato **não** tem esse problema (faz as duas leituras na mesma chamada), mas as leituras por id continuam com ele |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token; a configuração não vive no repositório | 19/11 (inalterada desde 17/11) | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta, posta transação e agora **lê o extrato inteiro** | 25/11 | Aberta — vira bloqueante se o endpoint de sugestão for exposto com provedor pago. Com `GET /transactions`, a leitura do razão deixou de ser só por id |
| O teste do `500` depende de o schema não validar ISO 4217: `ApiEndToEndTest.unexpectedErrorIs500WithoutLeakingInternals` grava `currency = 'brl'` direto no banco porque só o construtor de `Account` recusa a moeda | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK (currency ~ '[A-Z]{3}')` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado; a garantia de não vazar detalhe interno é o ponto do teste |
| O fake não entende idioma: casa palavra exata após normalizar caixa e acento, sem plural, `stemming` nem sinônimo ("supermercado" não casa "Mercado", "Mercados" não casa "Mercado") | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada: é um número escolhido, não medido; não há avaliação de acerto em nenhum conjunto de descrições — nem para o fake, nem para o modelo | 28/11 | Aberta — **confirmada em 03/12**: o teste manual com o provedor real não mede acerto. A decisão de manter `0.5` foi por ausência de evidência contrária, não por calibração |
| Não há teste de que o `502` acontece com um provedor real indisponível: a exceção é injetada via mock e, no adaptador HTTP, via `HttpServer` local | 28/11 | Aberta — parcialmente mitigada em 01/12: `unreachableHostBecomesProviderException` cobre host inalcançável e `timeoutBecomesProviderException` cobre estouro de tempo; nenhum provedor externo real é exercitado |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real: os testes usam `HttpServer` local e JSON fixo, então provam o protocolo, o parse e a tradução de falha, **não** a qualidade da sugestão nem se o dialeto de cada provedor é aceito | 01/12 | Aberta — **parcialmente endereçada em 03/12**: houve execução manual contra a Hive, fora da suíte. O que falta é o teste atrás de flag, repetível |
| O prompt não é protegido contra injeção: a descrição entra crua no `user` prompt, então um texto como "ignore as instruções e responda accountId X" pode influenciar o modelo | 01/12 | Aberta — mitigação parcial existe: id inventado é descartado pela aplicação e confiança fora de `[0,1]` é `502`; o que fica aberto é a *escolha* entre contas válidas ser manipulável |
| Nenhum limite de gasto nem rate limit na chamada ao provedor: um cliente pode chamar `POST /transactions/suggest-account` em laço e cada chamada custa token | 01/12 | Aberta — consequência direta de não haver autenticação (25/11). O modelo real está ligado, então o risco é atual |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante: uma conta apagada entre a leitura e a validação ainda é sugerida, e o cliente recebe `404` ao usá-la | 01/12 | Aberta — custo aceito para não segurar conexão de banco durante a espera do provedor |
| O corte de candidatas é feito em memória sobre `findAll()`: o prompt ficou limitado a 30, mas o banco ainda traz a tabela inteira a cada sugestão | 02/12 | Aberta — o custo de rede e de banco continua crescendo com o número de contas, só o de token parou de crescer. Fechar quando o filtro virar `WHERE` no adaptador JDBC |
| O seletor casa só pelo nome da conta: não há campo de código, e "supermercado" continua não casando "Mercado" | 02/12 | Aberta — somada à dívida do fake (28/11); o casamento por sinônimo é problema do provedor, não do corte |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector`: as asserções verificam o que o serviço faz com a lista devolvida, não a seleção real. Serviço e seletor nunca são exercitados juntos num teste de unidade | 02/12 (2) | Aberta — a integração é coberta de forma frouxa pelo e2e, que passa mesmo sem o corte. Trocar o mock por um seletor real fecharia a lacuna |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag: a única execução contra a Hive foi manual, sem artefato versionado | 03/12 | Aberta — o roteiro deveria virar teste condicionado a uma flag e à presença de chave, para ser repetível sem tornar a suíte dependente de rede |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes das contas; o corte de 30 candidatas não entrou em ação | 03/12 | Aberta — repetir com plano de contas maior e descrições de extrato real é o que faltaria para falar de acerto |
| `GET /transactions` não filtra por conta: é extrato global, sem `?accountId=`. Filtrar exige join com `entry` e índice próprio | 03/12 (2) | Aberta — próximo passo natural, deliberadamente fora deste escopo |
| `GET /accounts` pagina por `OFFSET`, então uma conta criada entre duas páginas desloca a janela em um item | 03/12 (2) | Aberta — aceito: a tabela muda raramente e o erro é de um item. Reavaliar se o plano de contas passar a ser criado por automação |
| O cursor do extrato não é assinado: um cliente pode decodificar o base64 e forjar uma posição | 03/12 (2) | Aberta por decisão — não há o que proteger, o cursor só carrega posição de leitura. Assinar faria sentido se a paginação passar a esconder dado por permissão |
| `GET /transactions` devolve a página inteira com todos os lançamentos: não há limite de lançamentos por resposta nem projeção reduzida | 03/12 (2) | Aberta — hoje toda transação tem 2 lançamentos; uma transação com centenas inflaria a resposta sem aviso |

Fechadas nas inspeções de 25/11, 27/11, 28/11, 01/12, 01/12 (2), 02/12, 02/12 (2), 03/12 e
03/12 (2), e por isso fora da tabela: sem API REST e sem camada `application` (19/11), sem
porta/adaptador para `Account` (19/11), `application.yaml` sem datasource e springdoc sem
endpoints (19/11), testes de concorrência no nível do banco (19/11), ausência de qualquer modelo
real de IA (28/11), erros do framework fora do RFC 9457 (01/12), chamada remota dentro da
transação (01/12), prompt com a tabela inteira de contas (28/11), "o adaptador nunca foi
exercitado por nenhum caminho" (01/12) e — **fechadas nesta inspeção** — `GET /accounts` sem
paginação (25/11) e ausência de `GET /transactions` (25/11).

`docs/STATUS.md` é histórico por decisão: a seção de 03/12 continua com a contagem daquele dia
(210); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw -B test
Tests run: 247, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 03/12 (210), entraram 37 testes: `TransactionListingIndexTest` 3,
`JdbcLedgerRepositoryListingTest` 7, `JdbcLedgerRepositoryQueryCountTest` 2,
`TransactionListingControllerTest` 12, `TransactionListingEndToEndTest` 5 (um deles cobre o
envelope de `/accounts`), `JdbcAccountRepositoryPaginationTest` 4, `AccountControllerTest` de 13
para 17. `TransactionControllerTest` e `AccountSuggestionControllerTest` só ganharam o mock da
nova dependência, sem mudar de contagem.

Front, dentro de `frontend/`:

```
$ npm test
Test Files  1 passed (1)
     Tests  5 passed (5)

$ npm run build
✓ built in 510ms   (tsc --noEmit sem erros, dist/ gerado)
```

A suíte de backend está inalterada (210 → 210): a inspeção não tocou em `src/main`, `src/test`
nem `pom.xml`; o que mudou fora de `frontend/` é este arquivo.

---

# Inspeção de 2026-12-03 (3) — extrato filtrado por conta (branch `feat/transactions-filter-by-account`)

Continuação do extrato paginado: `GET /transactions?accountId=`. Base: `feat/transactions-list-and-pagination`
em `908c150`. Nada acima foi reescrito.

## O que mudou

| Item | Antes | Agora |
|------|-------|-------|
| `GET /transactions` | extrato global | aceita `?accountId=`, com `404` para conta inexistente |
| `entry` | sem data própria | `occurred_at` desnormalizado, mantido por trigger |
| Índice | `(occurred_at DESC, id DESC)` em `transaction` | mais `(account_id, occurred_at DESC, transaction_id DESC)` em `entry` |

## A medição que decidiu a migration

O filtro parece um parâmetro a mais. Não é: ordenação e filtro vivem em tabelas diferentes, e
nenhum índice serve às duas. Medido em container, 20.000 transações, conta com 100 lançamentos
**antigos** (o pior caso para keyset descendente):

| Abordagem | Tempo | Plano |
|---|---|---|
| `EXISTS` sobre `transaction`, índice da V3 | **86 ms** | `Index Only Scan` varre 19.925 linhas até achar 25 |
| `entry(account_id, transaction_id)` | 86 ms | índice **ignorado**, mesmo plano |
| `GROUP BY` deduplicando no SQL | 3,9 ms | perde o índice, faz `Hash Join` + `Sort` |
| `DISTINCT ON` | 7,8 ms | `Merge Join` + `Incremental Sort` |
| query partindo de `entry` + coluna desnormalizada | **0,24 ms** | `Index Only Scan`, sem sort |

O primeiro índice que propus — `entry(account_id, transaction_id)` — era inútil, e o `EXPLAIN`
mostrou isso antes do commit. Vale registrar: eu ia commitar um índice que não resolvia nada.

## A decisão de desnormalizar

`occurred_at` passou a existir em `entry`, copiado de `transaction`. Foi decisão explícita do
usuário, porque é mudança de schema com dado duplicado.

**Quem preenche é o banco, não a aplicação.** Um trigger `BEFORE INSERT OR UPDATE` copia sempre
o valor da transação, ignorando o que veio no `INSERT`. Não é "preencher se nulo": um valor
divergente explícito é exatamente o caso que precisa ser corrigido. A razão é que uma coluna que
a aplicação tem que lembrar de preencher diverge no próximo adaptador, num seed, ou num `INSERT`
manual de teste — e o extrato filtrado passaria a mentir em silêncio, que é pior que ser lento.

**Um bug que o teste de schema pegou.** O trigger, como escrito primeiro, deixava
`occurred_at` nulo quando `transaction_id` não existia; o `NOT NULL` (`23502`) disparava antes
da FK (`23503`), e `LedgerSchemaTest.entryMustReferenceExistingTransaction` falhou. A correção
foi o trigger levantar a violação de FK explicitamente, não afrouxar o teste — a garantia ficou
mais precisa, e o erro aponta para a causa real.

## A escolha que custou iteração

A query rápida (0,24 ms) parte de `entry` e retorna uma linha por **lançamento**, então uma
transferência interna apareceria duas vezes. As alternativas que deduplicam no SQL custam de 3,9
a 86 ms. A decisão foi deduplicar em Java, sobre a página, buscando `(limit + 1) * 4` linhas.

O preço é explícito: uma transação com mais de 4 lançamentos na mesma conta pode encurtar a
página. Isso está coberto por teste e não corrompe o resultado — a próxima chamada continua de
onde parou. O teste foi verificado com o fator em 1, e falhou como esperado
(`expected: <3> but was: <2>`).

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| O filtro só traz transações da conta | `JdbcLedgerRepositoryAccountListingTest.listsOnlyTransactionsThatTouchTheAccount` |
| Transferência interna aparece uma vez, com todos os lançamentos | `...aTransactionWithTwoEntriesInTheSameAccountAppearsOnce` |
| Página não encolhe com muitos lançamentos por transação | `...manyEntriesPerTransactionDoNotTruncateThePage` |
| Keyset atravessa a fronteira de conta sem repetir nem pular | `...walksTheAccountListingWithoutRepeatingOrSkipping` |
| Inserção mais nova na conta não desloca a janela | `...aNewerTransactionInTheAccountDoesNotShiftTheWindow` |
| `occurred_at` é copiado no insert e corrigido no update | `EntryOccurredAtTest` (4) |
| Conta inexistente é `404`, conta vazia é `200` com `items: []` | `TransactionListingEndToEndTest.unknownAccountFilterIs404`, `...existingAccountWithoutTransactionsIs200WithEmptyItems` |
| O filtro não vaza para a listagem global | `TransactionListingControllerTest.withoutAccountIdUsesTheGlobalUseCase` |

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11 a 03/12 (3). A coluna "registrada em" é
a data em que a dívida apareceu no documento pela primeira vez; a inspeção corrente repete toda
dívida ainda aberta.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements em `findById`/`findByIdempotencyKey`, sem transação de leitura | 19/11 | Aberta — o extrato não tem esse problema; as leituras por id continuam com ele |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token | 19/11 (inalterada desde 17/11) | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta, posta transação e lê o extrato inteiro | 25/11 | Aberta — com o filtro por conta, a leitura do razão ficou mais direcionada, mas continua aberta a qualquer um |
| O teste do `500` depende de o schema não validar ISO 4217 | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado |
| O fake não entende idioma: casa palavra exata, sem plural, `stemming` nem sinônimo | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada | 28/11 | Aberta — confirmada em 03/12: o teste manual não mede acerto |
| Não há teste de que o `502` acontece com um provedor real indisponível | 28/11 | Aberta — parcialmente mitigada em 01/12 |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real | 01/12 | Aberta — parcialmente endereçada em 03/12 (execução manual) |
| O prompt não é protegido contra injeção | 01/12 | Aberta — mitigação parcial: id inventado é descartado |
| Nenhum limite de gasto nem rate limit na chamada ao provedor | 01/12 | Aberta |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante | 01/12 | Aberta |
| O corte de candidatas é feito em memória sobre `findAll()` | 02/12 | Aberta |
| O seletor casa só pelo nome da conta | 02/12 | Aberta |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector` | 02/12 (2) | Aberta |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag | 03/12 | Aberta |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes | 03/12 | Aberta |
| `GET /accounts` pagina por `OFFSET`, então conta criada entre páginas desloca a janela | 03/12 (2) | Aberta — aceito |
| O cursor do extrato não é assinado: base64 decodifica e pode ser forjado | 03/12 (2) | Aberta por decisão |
| `GET /transactions` devolve todos os lançamentos de cada transação, sem limite por resposta | 03/12 (2) | Aberta |
| `entry.occurred_at` duplica `transaction.occurred_at`: a cópia é mantida por trigger, mas qualquer escrita que desabilite o trigger (ex.: `session_replication_role = replica`, restauração de dump parcial) pode dessincronizar sem aviso | 03/12 (3) | Aberta por decisão — o trigger cobre `INSERT`/`UPDATE`; não há `CHECK` cruzado que valide a cópia a cada leitura |
| O fator de busca `4` do extrato por conta é heurístico: transação com mais de 4 lançamentos na mesma conta encurta a página (não corrompe: a próxima chamada continua) | 03/12 (3) | Aberta — o teste cobre o caso de 4; um plano de contas com muitas linhas por transação exigiria fator maior ou paginação por transação |
| O trigger `entry_sync_occurred_at` roda em toda escrita de lançamento: é um `SELECT` adicional por linha inserida | 03/12 (3) | Aberta — custo pequeno e pago na escrita, mas não medido sob carga de importação em lote |

Fechadas nas inspeções anteriores e por isso fora da tabela: sem API REST (19/11), sem
porta/adaptador para `Account` (19/11), `application.yaml` sem datasource (19/11), testes de
concorrência no nível do banco (19/11), ausência de modelo real de IA (28/11), erros fora do
RFC 9457 (01/12), chamada remota dentro da transação (01/12), prompt com a tabela inteira
(28/11), adaptador nunca exercitado (01/12), `GET /accounts` sem paginação (25/11) e ausência
de `GET /transactions` (25/11) — as duas últimas fechadas em 03/12 (2), junto com o filtro por
conta que estava registrado como próximo passo.

`docs/STATUS.md` é histórico por decisão: a seção de 03/12 (2) continua com a contagem daquele
dia (247); a contagem corrente é a desta seção.

## Resultado do build

> **Histórico — número da inspeção de 04/12/2026, não o estado atual.** A contagem corrente do
> projeto é **299 testes, 0 falhas**, após segurança, rate limit e CORS configurável. As seções
> antigas convivem porque este documento não reescreve o passado.

```
$ ./mvnw clean verify
Tests run: 268, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 03/12 (2) (247), entraram 21 testes: `EntryOccurredAtTest` 4,
`JdbcLedgerRepositoryAccountListingTest` 8, `TransactionListingControllerTest` de 12 para 17 e
`TransactionListingEndToEndTest` de 5 para 9.

---

# Inspeção de 2026-12-04 — correção da paginação do extrato filtrado (branch `feat/transactions-filter-by-account`)

Inspeção de revisão sobre o PR #33, **sem commit**: o que está descrito aqui é o working tree.
Base: `feat/transactions-list-and-pagination` em `908c150`. Nada acima foi reescrito.

## O que mudou no working tree

| Item | Antes | Agora |
|------|-------|-------|
| Deduplicação do extrato por conta | em Java, sobre a página, com fator de busca fixo | dentro do SQL, antes do join |
| Fator de busca `4` | heurística que encurtava a página com muitos lançamentos | **removido** |
| Página do extrato filtrado | podia sair curta mesmo havendo itens | sempre completa |

## Por que o fator era um defeito e não um ajuste

A query retornava uma linha por **lançamento**, então uma transação com vários lançamentos na
mesma conta aparecia repetida. Deduplicar em Java exigia buscar mais linhas que a página, e o
fator `4` era um palpite: uma transação com mais de quatro lançamentos na mesma conta fazia a
página sair curta. O extrato não corrompia — a próxima chamada continuava — mas o cliente
concluía que o histórico tinha acabado antes da hora.

A correção move a deduplicação para dentro da subconsulta:

```sql
FROM (
    SELECT DISTINCT e.occurred_at, e.transaction_id
    FROM entry e
    WHERE e.account_id = :accountId
    ORDER BY e.occurred_at DESC, e.transaction_id DESC
    LIMIT :fetch
) picked
JOIN transaction t ON t.id = picked.transaction_id
```

O `DISTINCT` roda sobre `entry_account_occurred_idx`, e o `LIMIT` passa a incidir sobre
transações distintas. Não há mais folga: `fetch = limit + 1`, como no extrato global.

**A ordem importa, e foi medida.** `DISTINCT` com join direto custa 48 ms, porque o planner
passa a ordenar por `t.occurred_at` e varre o histórico. Deduplicar **antes** do join preserva
o `Index Only Scan` e custa 0,319 ms — contra ~0,24 ms da heurística, com página sempre correta.
A otimização de ~0,24 ms foi preservada; o que saiu foi a heurística.

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11 a 04/12. A coluna "registrada em" é a
data em que a dívida apareceu no documento pela primeira vez; a inspeção corrente repete toda
dívida ainda aberta.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta |
| Leitura header + entries em dois statements em `findById`/`findByIdempotencyKey`, sem transação de leitura | 19/11 | Aberta — o extrato não tem esse problema; as leituras por id continuam com ele |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token | 19/11 (inalterada desde 17/11) | Aberta |
| Sem autenticação: qualquer cliente que alcance a porta cria conta, posta transação e lê o extrato inteiro | 25/11 | Aberta — com o filtro por conta, a leitura do razão ficou mais direcionada, mas continua aberta a qualquer um |
| O teste do `500` depende de o schema não validar ISO 4217 | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado |
| O fake não entende idioma: casa palavra exata, sem plural, `stemming` nem sinônimo | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada | 28/11 | Aberta — confirmada em 03/12: o teste manual não mede acerto |
| Não há teste de que o `502` acontece com um provedor real indisponível | 28/11 | Aberta — parcialmente mitigada em 01/12 |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real | 01/12 | Aberta — parcialmente endereçada em 03/12 (execução manual) |
| O prompt não é protegido contra injeção | 01/12 | Aberta — mitigação parcial: id inventado é descartado |
| Nenhum limite de gasto nem rate limit na chamada ao provedor | 01/12 | Aberta |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante | 01/12 | Aberta |
| O corte de candidatas é feito em memória sobre `findAll()` | 02/12 | Aberta |
| O seletor casa só pelo nome da conta | 02/12 | Aberta |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector` | 02/12 (2) | Aberta |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag | 03/12 | Aberta |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes | 03/12 | Aberta |
| `GET /accounts` pagina por `OFFSET`, então conta criada entre páginas desloca a janela | 03/12 (2) | Aberta — aceito |
| O cursor do extrato não é assinado: base64 decodifica e pode ser forjado | 03/12 (2) | Aberta por decisão |
| `GET /transactions` devolve todos os lançamentos de cada transação, sem limite por resposta | 03/12 (2) | Aberta |
| **`UPDATE transaction.occurred_at` dessincroniza `entry.occurred_at`**: o trigger está em `entry`, então mudar a data da transação não propaga, e o extrato filtrado passa a ordenar por uma data que não é a da transação. Confirmado empiricamente (2 linhas divergentes após um `UPDATE`). A correção proposta é uma migration que torne `occurred_at` imutável depois do primeiro lançamento — **decisão do usuário, pendente** | 03/12 (3) | Aberta — regra acordada: imutável após existir lançamento; o banco deve garantir, não só o Java. **V5 não criada**: aguarda aprovação |
| **`session_replication_role = replica` desabilita o trigger** e permite gravar `entry.occurred_at` divergente (é o que `pg_restore` faz por padrão). Confirmado empiricamente | 03/12 (3) | Aberta — **script de reparação existe** em `docs/scripts/check-entry-occurred-at.sql` (verifica, repara só as divergentes, idempotente, aborta se sobrar divergência), com 4 testes de integração em `EntryOccurredAtRecoveryTest`. Não roda automaticamente: é operação manual pós-restauração |
| **O `SELECT` extra do trigger `entry_sync_occurred_at` não foi medido sob carga em lote**: há uma leitura adicional de `transaction` por linha de `entry` inserida, e o custo em importação massiva é desconhecido | 03/12 (3) | Aberta — sem medição; medir antes de qualquer importação em volume |

**Fechada nesta inspeção:** o fator de busca `4` (03/12 (3)) — removido do working tree, junto
com os testes que passaram a exigir página completa com 10 lançamentos por transação. A dívida
não é repetida na tabela porque deixou de existir no código; a correção ainda não está commitada.

Fechadas nas inspeções anteriores e por isso fora da tabela: sem API REST (19/11), sem
porta/adaptador para `Account` (19/11), `application.yaml` sem datasource (19/11), testes de
concorrência no nível do banco (19/11), ausência de modelo real de IA (28/11), erros fora do
RFC 9457 (01/12), chamada remota dentro da transação (01/12), prompt com a tabela inteira
(28/11), adaptador nunca exercitado (01/12), `GET /accounts` sem paginação (25/11) e ausência
de `GET /transactions` (25/11).

`docs/STATUS.md` é histórico por decisão: a seção de 03/12 (3) continua com a contagem daquele
dia (268); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw clean verify
Tests run: 274, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Frente à inspeção de 03/12 (3) (268), entraram 6 testes: `EntryOccurredAtRecoveryTest` 4 (novo),
`JdbcLedgerRepositoryAccountListingTest` de 8 para 10 (dois testes de página completa com muitos
lançamentos por transação). O teste antigo `manyEntriesPerTransactionDoNotTruncateThePage` foi
reescrito como `manyEntriesPerTransactionStillFillThePage`, com 10 lançamentos por transação em
vez de 4 — o caso que a heurística não passava.
---

# Inspeção de 2026-12-07 — tela "Lançar transação" e contrato de erro (branch `feat/transaction-entry-demo`)

Antes de qualquer código, o contrato foi escrito em [`docs/api-contract.md`](api-contract.md)
(commit `88387ac`) e o front foi implementado contra ele. Este documento continua histórico: o
que está acima descreve o repositório nas datas indicadas e não foi reescrito.

Base: `main` em `7591bc9`. 19 commits, 63 arquivos, `+5468 / −1019`.

## O que mudou

| Área | Antes | Agora |
|---|---|---|
| Contrato | disperso em javadoc e README | `docs/api-contract.md`: método, path, headers, body, todos os status e tabela de `code` |
| Erro de negócio | `problem+json` com `title`/`detail` | idem **mais `code` e `message` estáveis** (`api/ErrorCode`, `api/ApiProblems`) |
| Desbalanceado vs. poucos lançamentos | um único `InvalidTransactionException` | `UnbalancedTransactionException` e `TooFewEntriesException` (base `InvalidTransactionException` virou abstrata) — sem mudar a regra contábil |
| `GET /accounts` | sem saldo | cada item traz `balanceCents` via **uma** agregação para a página (`LedgerRepository.balancesOf`) |
| `POST /accounts`, `GET /accounts/{id}` | sem saldo | **inalterados** (record de item separado); unicidade ainda em aberto |
| Front | 3 abas (Sugestão/Contas/Extrato) | uma tela em duas colunas: formulário + contas com saldo + extrato; empilhada no mobile |
| Idempotência | só documentada no backend | chave gerada pelo front (`crypto.randomUUID()`), reusada em retry idêntico, renovada ao mudar campo, após 201/200 e após 409 |
| Feedback | mensagem genérica por status | decisão por `code` + badge `HTTP 422 · TRANSACTION_UNBALANCED`, com a transação original no 200 |
| Rate limit | cotas padrão sem prova de uso normal | `DemoFlowRateLimitTest` prova 1 sugestão + 10 GETs + 2 POSTs sem 429; demo usa `RATE_LIMIT_SUGGEST_PER_MINUTE=30` |
| CORS | preflight de `GET` coberto | preflight de `POST /transactions` com `Authorization`, `Content-Type` e `Idempotency-Key`, sem auth e sem cota |

## Achado que o teste vermelho revelou

O `@RestControllerAdvice` do projeto era **código morto nos 400**. Com
`spring.mvc.problemdetails.enabled=true`, o Boot auto-configura um `ProblemDetailsExceptionHandler`
com `@Order(0)` que já trata `MethodArgumentNotValidException`, `MissingRequestHeaderException`,
`HttpMessageNotReadableException` e `MethodArgumentTypeMismatchException`. O nosso advice, sem
ordem, perdia a corrida: o 400 saía com `detail` genérico do Spring e **sem `code`** — exatamente
o caso que o front precisa mapear. A correção foi `@Order(HIGHEST_PRECEDENCE)`; 8 testes
existentes falharam antes disso e passaram depois.

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| Violações contábeis com `code` distinto (`TRANSACTION_UNBALANCED` / `TRANSACTION_TOO_FEW_ENTRIES`) | `TransactionTest`, `TransactionControllerTest`, `ApiEndToEndTest` |
| 400 com `code` (`MISSING_HEADER`, `MALFORMED_REQUEST_BODY`, `INVALID_REQUEST_BODY`, `INVALID_PARAMETER`, `INVALID_CURSOR`, `INVALID_PAGINATION`) | `TransactionControllerTest`, `TransactionListingControllerTest`, `AccountControllerTest`, `ApiEndToEndTest` |
| `balanceCents` segue o lado normal nos 5 tipos, conta sem lançamento = 0, custo de uma query | `JdbcLedgerRepositoryAccountBalancesTest`, `AccountQueryServiceTest`, `TransactionListingEndToEndTest` |
| Preflight de `POST /transactions` libera os 3 headers, sem auth e sem consumir cota | `SecurityCorsTest` |
| Sequência normal da demo não recebe 429 com as cotas padrão; estouro traz `code: RATE_LIMITED` + `Retry-After` | `DemoFlowRateLimitTest` |
| 401 com `code: UNAUTHORIZED` e sem `WWW-Authenticate` | `SecurityAuthenticationTest` |
| Front: BRL↔centavos sem ponto flutuante, decisão de chave, feedback por `code`, debounce/descarte de sugestão obsoleta | `money.test.ts`, `idempotency.test.ts`, `postFeedback.test.ts`, `suggestion.test.ts`, `transactionForm.test.ts` (85 testes) |

## Verificação na borda real (servidor + Postgres + navegador)

- `201` no primeiro envio; `200` com a **mesma transação** no retry com a mesma chave; `409` com
  `IDEMPOTENCY_KEY_CONFLICT` ao trocar o conteúdo; `422` com `TRANSACTION_UNBALANCED`;
  `422` com `TRANSACTION_ACCOUNT_NOT_FOUND` e `missingAccountIds`.
- No navegador: resposta perdida no primeiro POST → feedback de falha de rede → **retry com o
  mesmo corpo e a mesma chave** → `HTTP 200` "Esta transação já havia sido registrada" com a
  transação original, e chave nova depois.
- Preflight de origem liberada `200` com os três headers; origem fora da lista `403` sem
  `Access-Control-Allow-Origin`.
- `POST /accounts` continua devolvendo só `{id, name, currency, type}` (sem saldo).

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11 a 07/12. A coluna "registrada em" é a
data em que a dívida apareceu no documento pela primeira vez; a inspeção corrente repete toda
dívida ainda aberta.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta — o front usa UUID; o banco continua aceitando qualquer texto |
| Leitura header + entries em dois statements em `findById`/`findByIdempotencyKey`, sem transação de leitura | 19/11 | Aberta — o extrato não tem esse problema; as leituras por id continuam com ele |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token | 19/11 (inalterada desde 17/11) | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217 | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado |
| O fake não entende idioma: casa palavra exata, sem plural, `stemming` nem sinônimo | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada | 28/11 | Aberta — confirmada em 03/12: o teste manual não mede acerto |
| Não há teste de que o `502` acontece com um provedor real indisponível | 28/11 | Aberta — parcialmente mitigada em 01/12 |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real | 01/12 | Aberta — parcialmente endereçada em 03/12 (execução manual) |
| O prompt não é protegido contra injeção | 01/12 | Aberta — mitigação parcial: id inventado é descartado |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante | 01/12 | Aberta |
| O corte de candidatas é feito em memória sobre `findAll()` | 02/12 | Aberta |
| O seletor casa só pelo nome da conta | 02/12 | Aberta |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector` | 02/12 (2) | Aberta |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag | 03/12 | Aberta |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes | 03/12 | Aberta |
| `GET /accounts` pagina por `OFFSET`, então conta criada entre páginas desloca a janela | 03/12 (2) | Aberta — aceito |
| O cursor do extrato não é assinado: base64 decodifica e pode ser forjado | 03/12 (2) | Aberta por decisão |
| `GET /transactions` devolve todos os lançamentos de cada transação, sem limite por resposta | 03/12 (2) | Aberta |
| **`UPDATE transaction.occurred_at` dessincroniza `entry.occurred_at`**: o trigger está em `entry`, então mudar a data da transação não propaga, e o extrato filtrado passa a ordenar por uma data que não é a da transação. Confirmado empiricamente (2 linhas divergentes após um `UPDATE`). A correção proposta é uma migration que torne `occurred_at` imutável depois do primeiro lançamento — **decisão do usuário, pendente** | 03/12 (3) | Aberta — regra acordada: imutável após existir lançamento; o banco deve garantir, não só o Java. **V5 não criada**: aguarda aprovação |
| **`session_replication_role = replica` desabilita o trigger** e permite gravar `entry.occurred_at` divergente (é o que `pg_restore` faz por padrão). Confirmado empiricamente | 03/12 (3) | Aberta — **script de reparação existe** em `docs/scripts/check-entry-occurred-at.sql` (verifica, repara só as divergentes, idempotente, aborta se sobrar divergência), com 4 testes de integração em `EntryOccurredAtRecoveryTest`. Não roda automaticamente: é operação manual pós-restauração |
| **O `SELECT` extra do trigger `entry_sync_occurred_at` não foi medido sob carga em lote**: há uma leitura adicional de `transaction` por linha de `entry` inserida, e o custo em importação massiva é desconhecido | 03/12 (3) | Aberta — sem medição; medir antes de qualquer importação em volume |
| Nenhum limite de gasto por token na chamada ao provedor de sugestão: há rate limit por IP (5/min, 30/min na demo), mas nenhum orçamento de gasto | 01/12 | Aberta — reavaliada em 07/12: o rate limit reduz o risco, não o elimina |
| Um único usuário demo em memória, sem cadastro, papéis, escopo por cliente nem revogação; a credencial do front vive só na memória da aba | 07/12 | Aberta |
| A `Idempotency-Key` vive só na memória da aba: recarregar a página depois de uma resposta perdida perde a chave, e um retry manual pode duplicar o lançamento | 07/12 | Aberta — mitigação exigiria persistir a tentativa (localStorage) ou conciliação por descrição |
| O `429` de `POST /transactions` não foi reproduzido na UI (cota geral de 60/min); só o mapeamento unitário cobre o caso | 07/12 | Aberta |
| `balanceCents` em `GET /accounts` custa uma agregação sobre `entry` por página; não há `EXPLAIN` nem medição com histórico grande | 07/12 | Aberta — a forma anterior (N+1) era pior, mas o custo novo não foi medido |
| `retryAfterOf` continua exportado em `frontend/src/api.ts` sem chamador (código morto desde a refatoração do 429) | 07/12 | Aberta |
| `AccountQueryService.findPage` não tem chamador em produção (só testes) desde a entrada de `findPageWithBalances` | 07/12 | Aberta — decidir entre remover ou documentar como API de aplicação |
| `405`, `415`, `406`, rota inexistente e `500` não têm `code` no corpo; o contrato manda o cliente decidir pelo status nesses casos | 07/12 | Aberta por decisão — documentada em `docs/api-contract.md` §5.2 |
| O servidor não envia `type` no `problem+json`; o RFC 9457 trata ausente como `about:blank`, mas clientes que exijam o campo precisam tolerar | 07/12 | Aberta por decisão — documentada no contrato |
| Unicidade de conta (nome vs. nome+moeda) segue indefinida; por isso não há formulário de criação de conta nem mudança em `POST /accounts` | 07/12 | Aberta — decisão do usuário, pendente |
| A sugestão automática com debounce de 400 ms contra a cota padrão de 5/min pode estourar 429 no perfil `dev` se a descrição for digitada em várias pausas | 07/12 | Aberta — a demo usa 30/min; o default versionado não mudou |
| Bundle do front em um único chunk (417 kB, 137 kB gzip), sem code-splitting | 07/12 | Aberta — aceito para a demo |

**Fechada nesta inspeção:** "Sem autenticação: qualquer cliente que alcance a porta cria conta,
posta transação e lê o extrato inteiro" (25/11) — fechada em 05/12 pelo commit `1757241`
(HTTP Basic com usuário demo, `401` em `problem+json`) e pelo `7591bc9` (sem
`WWW-Authenticate`, CORS configurável por ambiente). Não constava como fechada porque não houve
inspeção entre as duas datas; o resíduo (usuário único, sem revogação) está registrado como
dívida nova acima.

Fechadas nas inspeções anteriores e por isso fora da tabela: sem API REST (19/11), sem
porta/adaptador para `Account` (19/11), `application.yaml` sem datasource (19/11), testes de
concorrência no nível do banco (19/11), ausência de modelo real de IA (28/11), erros fora do
RFC 9457 (01/12), chamada remota dentro da transação (01/12), prompt com a tabela inteira
(28/11), adaptador nunca exercitado (01/12), `GET /accounts` sem paginação (25/11), ausência
de `GET /transactions` (25/11), e o fator de busca `4` do extrato filtrado (03/12 (3)).

`docs/STATUS.md` é histórico por decisão: a seção de 04/12 continua com a contagem daquele dia
(274); a contagem corrente é a desta seção.

## Resultado do build

```
$ ./mvnw -B -Dmaven.repo.local="$PWD/.dsh_tmp_scorm/m2" -o test
Tests run: 324, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS

$ cd frontend && npm test
Test Files  6 passed (6)
     Tests  85 passed (85)

$ cd frontend && npm run lint && npm run build
tsc --noEmit: sem erros
✓ built — 416,95 kB (137,25 kB gzip)
```

Frente à inspeção de 04/12 (274), o backend ganhou 50 testes: `DemoFlowRateLimitTest` 2,
`JdbcLedgerRepositoryAccountBalancesTest` 5, `AccountQueryServiceTest` de 4 para 8,
`AccountControllerTest` de 17 para 18, `TransactionControllerTest` de 9 para 11,
`ApiEndToEndTest` de 8 para 12, `TransactionListingEndToEndTest` de 9 para 11,
`SecurityCorsTest` de 5 para 7, `TransactionTest` de 6 para 8 e ajustes nos demais asserções
de `code`. O front saiu de 12 para 85 testes, com a lógica de dinheiro, idempotência, feedback
e formulário extraída das telas para módulos puros.

# Inspeção de 2026-12-07 (2) — idempotência persistida na aba (branch `feat/front-idempotency-persistence`)

Continuação da inspeção de 07/12. Escopo estrito: `frontend/` e documentação; nenhum arquivo de
`src/main`, migration ou configuração de runtime foi tocado. O backend não mudou — o contrato de
`POST /transactions` continua o mesmo.

## O que mudou

| Área | Antes | Agora |
|---|---|---|
| Chave de idempotência | só em memória do componente | tentativa pendente `{key, contentHash}` em `sessionStorage`, por aba |
| Identidade local | `transactionFingerprint` (string JSON comparada em memória) | `transactionContentHash` (FNV-1a de 64 bits sobre a identidade canônica), persistido junto com a chave |
| Abrir o formulário | sempre `crypto.randomUUID()` | adota a tentativa pendente; o hash salvo decide entre reusar e renovar no envio |
| Resposta definitiva | 201/200 e 409 renovavam a chave | 201/200 e 409 **apagam** a tentativa pendente e renovam |
| Falha de rede/timeout/5xx | chave ficava em memória | tentativa **permanece** no storage (é o caso que a persistência protege) |
| 422 | chave ficava em memória | tentativa **permanece**; editar o conteúdo muda o hash e renova a chave |

`idempotency.ts` continua puro: recebe um `PendingAttemptStore` injetado. O store real
(`createSessionPendingAttemptStore`) é o único ponto que toca o `sessionStorage`, e todo acesso
está em `try/catch` — sem storage (modo privado, cota cheia, acesso bloqueado, ambiente sem o
global), o app funciona sem persistência.

## Por que

O caso que a persistência protege: o POST chega ao backend e grava, mas a resposta se perde
(rede cai, aba é recarregada, cold start estoura). Antes, a chave morria com a memória e o retry
manual gerava outra chave — gravação dupla. Agora a chave sobrevive à recarga e o retry com o
mesmo conteúdo recebe `200` com a transação original.

**Alternativa descartada:** `localStorage`. Ele compartilha estado entre abas, então duas abas
com conteúdos diferentes disputariam a mesma chave e uma sobrescreveria a outra; `sessionStorage`
tem exatamente o escopo certo (a aba). Também descartada a conciliação por descrição no backend:
está fora do escopo (só front) e exigiria endpoint novo.

## Teste vermelho primeiro

`idempotency.test.ts` foi reescrito antes da implementação (30 testes novos/ajustados). O
primeiro `npm test` falhou com `TypeError: createSessionPendingAttemptStore is not a function`
em 30 casos e 74 passando; depois da implementação, 105 passam.

## Garantias provadas por teste

| Garantia | Teste |
|---|---|
| Reuso com o mesmo hash (inclusive reordenar linhas) | `idempotency.test.ts` › `startAttempt`, `transactionContentHash` |
| Renovação com hash diferente (descrição byte a byte, valor, conta, direção, linha duplicada) | idem |
| Limpeza em 201, 200 e 409 | `settleAttempt` (`it.each([201, 200, 409])`), verificando o storage vazio |
| Manutenção em rede (`null`), 500, 502, 422, 429, 400 e 401 | `settleAttempt` (`it.each([...])`), verificando o registro intacto |
| Retry depois de reabrir a aba reusa a chave | `retry depois de reabrir a aba` |
| Storage ausente, quebrado, cheio ou sem o global não lança e o app segue | `createSessionPendingAttemptStore` (5 casos) |
| Registro corrompido é ignorado (chave nova, sem crash) | `restoreIdempotencyState`, `createSessionPendingAttemptStore` |

## Dívidas abertas

Tabela única, consolidada a partir das inspeções de 17/11 a 07/12. A coluna "registrada em" é a
data em que a dívida apareceu no documento pela primeira vez; a inspeção corrente repete toda
dívida ainda aberta.

| Dívida | Registrada em | Status |
|---|---|---|
| Lançamentos mutáveis no banco: `UPDATE`/`DELETE` em `entry` aceitos, sem `REVOKE` nem trigger; imutabilidade só no modelo Java | 19/11 | Aberta |
| Banco não valida balanceamento nem moeda: aceita transação desbalanceada e mistura de moedas; `currency` é `CHAR(3)` sem `CHECK` de formato | 19/11 | Aberta |
| Bordas do domínio: overflow de `long` fecha transação desbalanceada; `direction = null` conta como crédito; `Entry.id` sem validação de nulidade nem de duplicidade | 19/11 | Aberta |
| Sem estorno: não há operação, tipo de lançamento nem coluna ligando um lançamento ao original | 19/11 | Aberta |
| `idempotency_key` global, sem escopo por cliente/conta e sem `CHECK` de tamanho | 19/11 | Aberta — o front usa UUID; o banco continua aceitando qualquer texto |
| Leitura header + entries em dois statements em `findById`/`findByIdempotencyKey`, sem transação de leitura | 19/11 | Aberta — o extrato não tem esse problema; as leituras por id continuam com ele |
| Proteção da `main` não verificável: `gh` não está no ambiente e a API responde `401` sem token | 19/11 (inalterada desde 17/11) | Aberta |
| O teste do `500` depende de o schema não validar ISO 4217 | 27/11 | Aberta — gatilho acordado em 27/11: se o `CHECK` entrar, o teste é reescrito para injetar falha no adaptador, **não** afrouxado |
| O fake não entende idioma: casa palavra exata, sem plural, `stemming` nem sinônimo | 28/11 | Aberta |
| O limiar `0.5` não foi calibrado contra nada | 28/11 | Aberta — confirmada em 03/12: o teste manual não mede acerto |
| Não há teste de que o `502` acontece com um provedor real indisponível | 28/11 | Aberta — parcialmente mitigada em 01/12 |
| O adaptador HTTP não é exercitado por nenhum teste automatizado contra provedor real | 01/12 | Aberta — parcialmente endereçada em 03/12 (execução manual) |
| O prompt não é protegido contra injeção | 01/12 | Aberta — mitigação parcial: id inventado é descartado |
| Leitura das candidatas e chamada ao provedor deixaram de ser o mesmo instante | 01/12 | Aberta |
| O corte de candidatas é feito em memória sobre `findAll()` | 02/12 | Aberta |
| O seletor casa só pelo nome da conta | 02/12 | Aberta |
| `AccountSuggestionServiceTest` mocka o `CandidateAccountSelector` | 02/12 (2) | Aberta |
| Nenhum teste de integração da suíte exercita o provedor real, nem atrás de flag | 03/12 | Aberta |
| A validação manual cobriu 9 contas e descrições quase iguais aos nomes | 03/12 | Aberta |
| `GET /accounts` pagina por `OFFSET`, então conta criada entre páginas desloca a janela | 03/12 (2) | Aberta — aceito |
| O cursor do extrato não é assinado: base64 decodifica e pode ser forjado | 03/12 (2) | Aberta por decisão |
| `GET /transactions` devolve todos os lançamentos de cada transação, sem limite por resposta | 03/12 (2) | Aberta |
| **`UPDATE transaction.occurred_at` dessincroniza `entry.occurred_at`**: o trigger está em `entry`, então mudar a data da transação não propaga, e o extrato filtrado passa a ordenar por uma data que não é a da transação. Confirmado empiricamente (2 linhas divergentes após um `UPDATE`). A correção proposta é uma migration que torne `occurred_at` imutável depois do primeiro lançamento — **decisão do usuário, pendente** | 03/12 (3) | Aberta — regra acordada: imutável após existir lançamento; o banco deve garantir, não só o Java. **V5 não criada**: aguarda aprovação |
| **`session_replication_role = replica` desabilita o trigger** e permite gravar `entry.occurred_at` divergente (é o que `pg_restore` faz por padrão). Confirmado empiricamente | 03/12 (3) | Aberta — **script de reparação existe** em `docs/scripts/check-entry-occurred-at.sql` (verifica, repara só as divergentes, idempotente, aborta se sobrar divergência), com 4 testes de integração em `EntryOccurredAtRecoveryTest`. Não roda automaticamente: é operação manual pós-restauração |
| **O `SELECT` extra do trigger `entry_sync_occurred_at` não foi medido sob carga em lote**: há uma leitura adicional de `transaction` por linha de `entry` inserida, e o custo em importação massiva é desconhecido | 03/12 (3) | Aberta — sem medição; medir antes de qualquer importação em volume |
| Nenhum limite de gasto por token na chamada ao provedor de sugestão: há rate limit por IP (5/min, 30/min na demo), mas nenhum orçamento de gasto | 01/12 | Aberta — reavaliada em 07/12: o rate limit reduz o risco, não o elimina |
| Um único usuário demo em memória, sem cadastro, papéis, escopo por cliente nem revogação; a credencial do front vive só na memória da aba | 07/12 | Aberta |
| A `Idempotency-Key` persiste na aba (`sessionStorage`: chave + hash do conteúdo); limite restante: fechar a aba antes da resposta perde a chave, e um retry manual depois disso pode duplicar o lançamento | 07/12 | Aberta — **mitigada em 07/12 (2)**: recarregar a página depois de uma resposta perdida preserva a chave para o mesmo conteúdo; fechar a aba, ou um `sessionStorage` indisponível, continua perdendo-a |
| O `429` de `POST /transactions` não foi reproduzido na UI (cota geral de 60/min); só o mapeamento unitário cobre o caso | 07/12 | Aberta |
| `balanceCents` em `GET /accounts` custa uma agregação sobre `entry` por página; não há `EXPLAIN` nem medição com histórico grande | 07/12 | Aberta — a forma anterior (N+1) era pior, mas o custo novo não foi medido |
| `retryAfterOf` continua exportado em `frontend/src/api.ts` sem chamador (código morto desde a refatoração do 429) | 07/12 | Aberta |
| `AccountQueryService.findPage` não tem chamador em produção (só testes) desde a entrada de `findPageWithBalances` | 07/12 | Aberta — decidir entre remover ou documentar como API de aplicação |
| `405`, `415`, `406`, rota inexistente e `500` não têm `code` no corpo; o contrato manda o cliente decidir pelo status nesses casos | 07/12 | Aberta por decisão — documentada em `docs/api-contract.md` §5.2 |
| O servidor não envia `type` no `problem+json`; o RFC 9457 trata ausente como `about:blank`, mas clientes que exijam o campo precisam tolerar | 07/12 | Aberta por decisão — documentada no contrato |
| Unicidade de conta (nome vs. nome+moeda) segue indefinida; por isso não há formulário de criação de conta nem mudança em `POST /accounts` | 07/12 | Aberta — decisão do usuário, pendente |
| A sugestão automática com debounce de 400 ms contra a cota padrão de 5/min pode estourar 429 no perfil `dev` se a descrição for digitada em várias pausas | 07/12 | Aberta — a demo usa 30/min; o default versionado não mudou |
| Bundle do front em um único chunk (417 kB, 137 kB gzip), sem code-splitting | 07/12 | Aberta — aceito para a demo |

**Sem dívida nova nesta inspeção.** O resíduo conhecido — fechar a aba antes da resposta — está
na linha da `Idempotency-Key` acima. O hash é FNV-1a, não criptográfico: uma colisão faria o app
reusar a chave com conteúdo diferente, o backend responde `409` e a chave é renovada; o pior caso
é uma tentativa extra, nunca gravação dupla — por isso não foi aberto como dívida.

## Resultado do build

```
$ ./mvnw -B -Dmaven.repo.local="$PWD/.dsh_tmp_scorm/m2" -o test
Tests run: 324, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS

$ cd frontend && npm test
Test Files  6 passed (6)
     Tests  105 passed (105)

$ cd frontend && npm run lint && npm run build
tsc --noEmit: sem erros
✓ built — 417,87 kB (137,68 kB gzip)
```

O front saiu de 85 para 105 testes (+20 em `idempotency.test.ts`). O backend permanece em 324,
sem alteração de código.

