# Ambiente local de desenvolvimento

Este diretório guarda o que é de desenvolvimento e **não** deve entrar em produção. Nada aqui
é aplicado automaticamente: nem pelo Flyway, nem no boot da aplicação.

| Arquivo | Para que serve |
|---|---|
| `../../docker-compose.yml` | Postgres 17 local, com volume nomeado |
| `seed-accounts.sql` | Plano de contas pessoal para exercitar a sugestão |

## Aviso sobre a porta

O `application.yaml` usa `localhost:5432`, e é a mesma porta que o `docker-compose.yml` publica —
o default funciona sem nenhuma variável. Se você tiver outro Postgres já ocupando a 5432, mude a
porta do compose e informe a URL:

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5433/ll ./mvnw spring-boot:run
```

Banco, usuário e senha são `ll`, `postgres` e `pw` nos dois. É um banco descartável de
desenvolvimento, não um ambiente real.

## Subir o banco, aplicar o seed e subir a aplicação

```bash
# 1) banco no ar, esperando aceitar conexão
docker compose up -d --wait

# 2) suba a aplicação uma vez: o Flyway aplica V1 e V2 no boot e cria a tabela de histórico.
#    Deixe subir até "Started LedgerlensApplication" e pare com Ctrl+C.
./mvnw spring-boot:run

# 3) com o schema migrado, aplique o seed (idempotente):
docker compose exec -T db psql -U postgres -d ll -v ON_ERROR_STOP=1 < docs/dev/seed-accounts.sql

# 4) suba a aplicação de novo, agora com as contas no banco
./mvnw spring-boot:run
```

A ordem importa por dois motivos, e os dois foram observados na prática:

Rodar o seed antes do primeiro boot falha com `relation "account" does not exist`, porque são as
migrations que criam as tabelas.

Aplicar `V1` e `V2` à mão com `psql`, em vez de deixar o Flyway, cria as tabelas **sem** a tabela
de histórico dele, e o boot seguinte falha com `Found non-empty schema(s) "public" but no schema
history table`. Nesse caso, `docker compose down -v` e recomece do passo 1. Nunca rode as
migrations manualmente: quem aplica é o Flyway, no boot.

## Limpar tudo

```bash
docker compose down -v    # -v apaga o volume nomeado, junto com schema e dados
```

## Suggester real

Para exercitar o adaptador HTTP em vez do fake, exporte `LEDGERLENS_SUGGESTER_API_KEY` no
ambiente de quem roda a aplicação, além de `LEDGERLENS_SUGGESTER_BASE_URL`,
`LEDGERLENS_SUGGESTER_MODEL` e, se o provedor não servir chat em `/v1/chat/completions`,
`LEDGERLENS_SUGGESTER_PATH`. Sem a chave, a aplicação sobe com o fake e nenhuma chamada de rede
acontece. Nenhum valor de chave é registrado neste repositório.
