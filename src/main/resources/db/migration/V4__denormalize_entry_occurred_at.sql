-- Desnormaliza occurred_at em entry para tornar o extrato filtrado por conta rápido.
--
-- PROBLEMA QUE ISSO RESOLVE
-- GET /transactions?accountId= filtra por account_id (que vive em entry) e ordena por
-- occurred_at (que vive em transaction). Sem desnormalizar, o Postgres não consegue usar
-- um índice para as duas coisas: medido com 20.000 transações e uma conta com 100
-- lançamentos antigos, o plano varria 19.925 linhas do índice da V3 antes de achar as 25
-- da página — 45 ms em vez de 0,1 ms. Um índice em entry(account_id, transaction_id) não
-- ajuda, porque a ordenação continua em outra tabela.
--
-- CUSTO ACEITO
-- O dado passa a existir em dois lugares. A coluna pode divergir de transaction.occurred_at
-- e o extrato filtrado passaria a mentir em silêncio — pior que ser lento. Por isso quem
-- preenche é o BANCO, num trigger, e não a aplicação: um trigger vale para todo INSERT e
-- todo UPDATE, inclusive SQL à mão, seed e um futuro adaptador que esqueça o campo.
-- A aplicação não precisa saber que a coluna existe.

-- 1) Coluna nullable primeiro: o backfill precisa rodar antes do NOT NULL.
ALTER TABLE entry ADD COLUMN occurred_at TIMESTAMPTZ;

-- 2) Backfill das linhas existentes, a partir da transação dona do lançamento.
UPDATE entry e
SET occurred_at = t.occurred_at
FROM transaction t
WHERE t.id = e.transaction_id;

-- 3) Agora a coluna pode ser obrigatória: toda linha tem valor e o trigger mantém assim.
ALTER TABLE entry ALTER COLUMN occurred_at SET NOT NULL;

-- 4) O trigger: SEMPRE sobrescreve occurred_at com o da transação, ignorando o que veio.
--    Não é "preencher se nulo": um valor divergente explícito é exatamente o caso que
--    precisa ser corrigido, não preservado.
CREATE FUNCTION entry_sync_occurred_at() RETURNS TRIGGER AS $$
DECLARE
    parent TIMESTAMPTZ;
BEGIN
    SELECT occurred_at INTO parent
    FROM transaction
    WHERE id = NEW.transaction_id;

    -- Transação inexistente: deixar NEW.occurred_at nulo faria o NOT NULL (23502) disparar
    -- antes da FOREIGN KEY (23503), e o erro passaria a apontar para a coluna errada. Ao
    -- levantar aqui, quem quebrou a FK recebe a violação de FK, que é a causa real.
    IF parent IS NULL THEN
        RAISE EXCEPTION 'entry references a transaction that does not exist: %', NEW.transaction_id
            USING ERRCODE = 'foreign_key_violation';
    END IF;

    NEW.occurred_at := parent;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER entry_sync_occurred_at
    BEFORE INSERT OR UPDATE OF transaction_id, occurred_at ON entry
    FOR EACH ROW
    EXECUTE FUNCTION entry_sync_occurred_at();

-- 5) O índice do extrato filtrado: igualdade por conta, faixa por (occurred_at, transaction_id).
--    Nessa ordem o Postgres localiza a conta e lê a página já ordenada, sem sort.
--
--    O desempate é transaction_id, não id: o cursor do extrato ancora em
--    (occurred_at, transaction_id) — a mesma dupla do extrato global. Usar entry.id como
--    desempate daria ao cursor da conta uma semântica diferente da do cursor global, e o
--    cliente que trocasse de endpoint veria posições incompatíveis.
CREATE INDEX entry_account_occurred_idx
    ON entry (account_id, occurred_at DESC, transaction_id DESC);

-- O índice (account_id, transaction_id) fica redundante com o da V1 (entry_transaction_id_idx)
-- para o join e com o novo para o filtro; não é criado.
