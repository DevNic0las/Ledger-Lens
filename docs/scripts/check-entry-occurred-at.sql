-- Verificação e reparação de divergência entre entry.occurred_at e transaction.occurred_at.
--
-- NÃO é migration. Vive em docs/scripts/ de propósito: o Flyway aplica tudo que está em
-- src/main/resources/db/migration, e uma rotina operacional não deve rodar no boot, em
-- produção nem nos testes.
--
-- QUANDO USAR
-- Depois de restaurar um backup, especialmente se a restauração usou
-- `session_replication_role = replica` (o que pg_restore faz por padrão) ou
-- `ALTER TABLE ... DISABLE TRIGGER`. Nesses modos os triggers de usuário NÃO rodam, então
-- linhas podem entrar em entry.occurred_at com valor diferente do da transação dona.
--
-- COMO USAR
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f docs/scripts/check-entry-occurred-at.sql
--
-- Variável opcional: repair=1 aplica a correção (default: só relata).
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v repair=1 \
--        -f docs/scripts/check-entry-occurred-at.sql
--
-- O script é IDEMPOTENTE: rodar de novo sem divergência não altera nada, e reparar duas
-- vezes corrige o mesmo conjunto (a segunda não encontra nada). Tudo roda numa transação:
-- ou repara tudo, ou não repara nada.

\set ON_ERROR_STOP on

BEGIN;

-- 1) Fotografia ANTES: quantas linhas divergem.
CREATE TEMP TABLE divergence_before ON COMMIT DROP AS
SELECT e.id,
       e.transaction_id,
       e.occurred_at AS entry_occurred_at,
       t.occurred_at AS transaction_occurred_at
FROM entry e
JOIN transaction t ON t.id = e.transaction_id
WHERE e.occurred_at IS DISTINCT FROM t.occurred_at;

\echo '--- ANTES ---'
SELECT count(*) AS divergentes_antes FROM divergence_before;

-- 2) Reparação: só as linhas divergentes, com transaction.occurred_at como fonte da verdade.
--    Bloco condicional para que o script funcione só como verificação por padrão.
\if :{?repair}
\if :repair
UPDATE entry e
SET occurred_at = t.occurred_at
FROM transaction t
WHERE t.id = e.transaction_id
  AND e.occurred_at IS DISTINCT FROM t.occurred_at;

\echo '--- REPARACAO APLICADA ---'
SELECT count(*) AS linhas_corrigidas FROM divergence_before;
\endif
\endif

-- 3) Validação DEPOIS: a mesma consulta do passo 1.
\echo '--- DEPOIS ---'
SELECT count(*) AS divergentes_depois
FROM entry e
JOIN transaction t ON t.id = e.transaction_id
WHERE e.occurred_at IS DISTINCT FROM t.occurred_at;

-- 4) Guarda-corpo só no modo de reparação.
--    Em modo de verificação, encontrar divergência é o resultado esperado — abortar ali
--    tornaria o script inútil para diagnóstico. Na reparação, sobrar divergência significa
--    que a correção não pegou (permissão, trigger que reescreve, linha bloqueada), e aí a
--    transação inteira precisa ser revertida em vez de commitar meia correção.
\if :{?repair}
\if :repair
DO $$
DECLARE
    remaining bigint;
BEGIN
    SELECT count(*) INTO remaining
    FROM entry e
    JOIN transaction t ON t.id = e.transaction_id
    WHERE e.occurred_at IS DISTINCT FROM t.occurred_at;

    IF remaining > 0 THEN
        RAISE EXCEPTION 'ainda existem % linhas divergentes; transacao revertida', remaining;
    END IF;
END;
$$;
\echo '--- CONSISTENTE ---'
\endif
\endif

COMMIT;
