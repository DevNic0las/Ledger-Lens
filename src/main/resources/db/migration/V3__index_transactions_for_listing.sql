-- Índice do extrato: GET /transactions pagina por (occurred_at, id) em ordem descendente.
--
-- Sem ele, cada página é seq scan da tabela transaction seguida de sort — o custo cresce com
-- o histórico inteiro, não com o tamanho da página. A V1 só criou índices em entry, porque
-- até aqui nenhuma leitura listava transações.
--
-- Ordem DESC e as duas colunas: o keyset compara a dupla (occurred_at, id) e ordena assim.
-- occurred_at sozinho empata com facilidade (várias transações no mesmo microssegundo), e o
-- id é o desempate estável. Com o índice na mesma ordem da query, o Postgres lê a faixa já
-- ordenada e para no LIMIT, sem sort.
CREATE INDEX transaction_occurred_at_id_idx
    ON transaction (occurred_at DESC, id DESC);
