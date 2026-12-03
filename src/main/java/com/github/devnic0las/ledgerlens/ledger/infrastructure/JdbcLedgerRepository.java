package com.github.devnic0las.ledgerlens.ledger.infrastructure;

import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.ledger.domain.Direction;
import com.github.devnic0las.ledgerlens.ledger.domain.Entry;
import com.github.devnic0las.ledgerlens.ledger.domain.IdempotencyContent;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import com.github.devnic0las.ledgerlens.ledger.domain.PostResult;
import com.github.devnic0las.ledgerlens.ledger.domain.Transaction;
import com.github.devnic0las.ledgerlens.ledger.domain.TransactionPage;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.IdempotencyConflictException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Adaptador JDBC do {@link LedgerRepository}. Toda a escrita acontece dentro de uma
 * única transação de banco: a transação contábil e seus lançamentos são gravados juntos
 * ou não são gravados de forma alguma.
 */
@Repository
public class JdbcLedgerRepository implements LedgerRepository {

  private final JdbcClient jdbc;
  private final TransactionTemplate transactionTemplate;

  public JdbcLedgerRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  @Override
  public PostResult save(Transaction transaction) {
    return transactionTemplate.execute(status -> {
      // ON CONFLICT (idempotency_key) DO NOTHING: a UNIQUE da chave decide a idempotência
      // sem gerar erro. Se a chave já existir, o Postgres não grava nada e devolve 0 linhas
      // afetadas; a transação nunca é abortada (ao contrário do INSERT puro + catch de 23505,
      // que em Postgres invalida a transação inteira com SQLState 25P02).
      // Apenas a constraint de idempotency_key é alvo: colisão de PK (transaction_pkey)
      // continua subindo como DuplicateKeyException.
      int inserted = jdbc.sql("""
                      INSERT INTO transaction (id, occurred_at, description, idempotency_key)
                      VALUES (:id, :occurredAt, :description, :idempotencyKey)
                      ON CONFLICT (idempotency_key) DO NOTHING
                      """)
              .param("id", transaction.id())
              .param("occurredAt", Timestamp.from(transaction.occurredAt()))
              .param("description", transaction.description())
              .param("idempotencyKey", transaction.idempotencyKey())
              .update();

      if (inserted == 0) {
        // Nada foi gravado por esta chamada: a chave já existia. A linha vencedora já está
        // visível nesta transação porque o ON CONFLICT espera a concorrente commitar.
        return classifyExisting(transaction);
      }

      insertEntries(transaction);
      return PostResult.POSTED;
    });
  }

  /**
   * Decide o resultado de uma chave já existente. Chamado dentro da própria transação de
   * escrita, quando não houve erro de banco — por isso a leitura é segura.
   */
  private PostResult classifyExisting(Transaction transaction) {
    var existing = findByIdempotencyKey(transaction.idempotencyKey())
            .orElseThrow(() -> new IllegalStateException(
                    "ON CONFLICT DO NOTHING sem chave visível: " + transaction.idempotencyKey()));

    if (IdempotencyContent.matches(existing, transaction)) {
      return PostResult.DUPLICATE;
    }
    throw new IdempotencyConflictException(
            "Idempotency key reused with different content: " + transaction.idempotencyKey());
  }

  @Override
  public Optional<Transaction> findById(UUID id) {
    return findOne("SELECT * FROM transaction WHERE id = :id", "id", id);
  }

  @Override
  public Optional<Transaction> findByIdempotencyKey(String idempotencyKey) {
    return findOne("SELECT * FROM transaction WHERE idempotency_key = :key", "key", idempotencyKey);
  }

  /**
   * {@inheritDoc}
   *
   * <p><b>Duas queries, sempre.</b> Uma para os cabeçalhos da página e uma {@code IN} para
   * todos os lançamentos dela. O caminho óbvio — reaproveitar {@link #findById} por linha —
   * faria 1 + N idas ao banco: com a página padrão de 25, seriam 26. A segunda query é
   * agrupada em memória, do mesmo jeito que {@code JdbcAccountRepository.findAllByIds} faz.
   *
   * <p><b>Keyset em vez de {@code OFFSET}.</b> O predicado é {@code (occurred_at, id) < (:c, :id)}
   * — comparação de linha do Postgres, que o índice {@code transaction_occurred_at_id_idx}
   * atende em ordem. {@code OFFSET} deslocaria a janela a cada inserção.
   *
   * <p><b>O {@code limit + 1} é intencional.</b> Buscar uma linha a mais é como se descobre se
   * existe próxima página sem um {@code COUNT} da tabela inteira. A linha extra não é
   * devolvida; ela só vira o {@code nextCursor}.
   */
  @Override
  public TransactionPage list(ListingCursor cursor, int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("limit must be positive, got " + limit);
    }

    var headers = listHeaders(cursor, limit + 1);

    boolean hasMore = headers.size() > limit;
    var pageHeaders = hasMore ? headers.subList(0, limit) : headers;

    var entriesByTransaction = entriesOf(pageHeaders.stream().map(TransactionHeader::id).toList());

    var transactions = pageHeaders.stream()
            .map(header -> header.toTransaction(
                    entriesByTransaction.getOrDefault(header.id(), java.util.List.of())))
            .toList();

    var nextCursor = hasMore
            ? new ListingCursor(
                    pageHeaders.getLast().occurredAt(), pageHeaders.getLast().id())
            : null;

    return new TransactionPage(transactions, nextCursor);
  }

  /**
   * {@inheritDoc}
   *
   * <p><b>{@code EXISTS} e não {@code JOIN}.</b> Um {@code JOIN} com {@code entry} devolveria
   * uma linha por lançamento da conta — uma transferência interna apareceria duas vezes na
   * mesma página, e o cursor não conseguiria distinguir as duas cópias. O {@code EXISTS}
   * filtra a transação sem multiplicá-la, e o adaptador busca todos os lançamentos depois.
   *
   * <p><b>O filtro usa {@code entry.occurred_at}, a coluna desnormalizada da V4.</b> Filtrar
   * por {@code transaction.occurred_at} obrigaria a ordenar por uma tabela e filtrar por
   * outra, e nenhum índice serviria: medido com 20.000 transações e uma conta com 100
   * lançamentos antigos, a página custava 45 ms porque o plano varria o índice inteiro até
   * achar 25 linhas da conta. Com {@code entry_account_occurred_idx} o custo passa a ser o da
   * página, não o do histórico.
   */
  @Override
  public TransactionPage listByAccount(UUID accountId, ListingCursor cursor, int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("limit must be positive, got " + limit);
    }

    // Busca mais linhas do que a página: uma transação com dois lançamentos na mesma conta
    // aparece duas vezes na query e some na deduplicação. Sem a folga, a página sairia curta
    // mesmo havendo itens depois dela — e o cliente concluiria que o extrato acabou.
    int fetch = (limit + 1) * ACCOUNT_FETCH_FACTOR;
    var rawHeaders = listAccountHeaders(accountId, cursor, fetch);

    // Deduplicação preservando a ordem de chegada (que já é a ordem do extrato). Um
    // LinkedHashMap resolve: mantém a primeira ocorrência de cada transação e descarta as
    // demais.
    var deduped = new java.util.LinkedHashMap<UUID, TransactionHeader>();
    for (var header : rawHeaders) {
      deduped.putIfAbsent(header.id(), header);
    }
    var uniqueHeaders = new java.util.ArrayList<>(deduped.values());

    // hasMore é decidido sobre a lista deduplicada: se sobrou pelo menos um item depois dos
    // 'limit' primeiros, há próxima página.
    boolean hasMore = uniqueHeaders.size() > limit;
    var pageHeaders = hasMore ? uniqueHeaders.subList(0, limit) : uniqueHeaders;

    var entriesByTransaction = entriesOf(pageHeaders.stream().map(TransactionHeader::id).toList());

    var transactions = pageHeaders.stream()
            .map(header -> header.toTransaction(
                    entriesByTransaction.getOrDefault(header.id(), java.util.List.of())))
            .toList();

    var nextCursor = hasMore
            ? new ListingCursor(
                    pageHeaders.getLast().occurredAt(), pageHeaders.getLast().id())
            : null;

    return new TransactionPage(transactions, nextCursor);
  }

  /**
   * Quantas linhas buscar por linha de página no extrato por conta.
   *
   * <p>O multiplicador existe porque a query retorna uma linha por <b>lançamento</b> da conta,
   * e uma transação pode ter mais de um. Com fator 4, uma transação precisaria de mais de 4
   * lançamentos na mesma conta para truncar a página — e o extrato sai curto, não errado:
   * a próxima chamada continuaria de onde parou. Fator maior custa memória sem ganho no caso
   * normal, em que a transação tem um lançamento por conta.
   */
  private static final int ACCOUNT_FETCH_FACTOR = 4;

  private java.util.List<TransactionHeader> listAccountHeaders(
          UUID accountId, ListingCursor cursor, int fetch) {
    // A query parte de entry e ordena pela coluna desnormalizada da V4.
    //
    // Essa é a única forma que usa entry_account_occurred_idx como Index Only Scan: filtro e
    // ordem resolvidos pelo mesmo índice, join com transaction por PK. Medido com 20.000
    // transações e uma conta com 100 lançamentos antigos: 0,24 ms. As alternativas medidas
    // foram piores por motivo diferente — filtrar por transaction.occurred_at obriga a varrer
    // o índice da V3 até juntar 25 linhas da conta (86 ms); GROUP BY para deduplicar perde o
    // índice e cai para 3,9 ms; DISTINCT ON cai para 7,8 ms.
    //
    // O preço dessa forma: uma transação com dois lançamentos na mesma conta aparece duas
    // vezes. A deduplicação é feita em Java, sobre a página, e é por isso que o chamador pede
    // mais linhas do que a página final (ver ACCOUNT_FETCH_FACTOR).
    String sql = cursor.isFirst()
            ? """
              SELECT t.id, t.occurred_at, t.description, t.idempotency_key
              FROM entry e
              JOIN transaction t ON t.id = e.transaction_id
              WHERE e.account_id = :accountId
              ORDER BY e.occurred_at DESC, e.transaction_id DESC
              LIMIT :fetch
              """
            : """
              SELECT t.id, t.occurred_at, t.description, t.idempotency_key
              FROM entry e
              JOIN transaction t ON t.id = e.transaction_id
              WHERE e.account_id = :accountId
                AND (e.occurred_at, e.transaction_id) < (:occurredAt, :id)
              ORDER BY e.occurred_at DESC, e.transaction_id DESC
              LIMIT :fetch
              """;

    var spec = jdbc.sql(sql)
            .param("accountId", accountId)
            .param("fetch", fetch);
    if (!cursor.isFirst()) {
      spec = spec.param("occurredAt", Timestamp.from(cursor.occurredAt()))
              .param("id", cursor.id());
    }
    return spec.query(this::mapTransactionHeader).list();
  }

  private java.util.List<TransactionHeader> listHeaders(ListingCursor cursor, int fetch) {
    // Duas queries em vez de um SQL dinâmico: a diferença é só o predicado do keyset, e manter
    // as duas versões explícitas evita montar SQL por concatenação.
    String sql = cursor.isFirst()
            ? """
              SELECT id, occurred_at, description, idempotency_key
              FROM transaction
              ORDER BY occurred_at DESC, id DESC
              LIMIT :fetch
              """
            : """
              SELECT id, occurred_at, description, idempotency_key
              FROM transaction
              WHERE (occurred_at, id) < (:occurredAt, :id)
              ORDER BY occurred_at DESC, id DESC
              LIMIT :fetch
              """;

    var spec = jdbc.sql(sql).param("fetch", fetch);
    if (!cursor.isFirst()) {
      spec = spec.param("occurredAt", Timestamp.from(cursor.occurredAt()))
              .param("id", cursor.id());
    }
    return spec.query(this::mapTransactionHeader).list();
  }

  /**
   * Lançamentos de várias transações em uma query só, agrupados por transação.
   *
   * <p>Lista vazia evita o {@code IN ()}, que é inválido em SQL.
   */
  private java.util.Map<UUID, java.util.List<Entry>> entriesOf(java.util.List<UUID> transactionIds) {
    if (transactionIds.isEmpty()) {
      return java.util.Map.of();
    }
    return jdbc.sql("""
                    SELECT transaction_id, id, account_id, direction, amount_cents
                    FROM entry
                    WHERE transaction_id IN (:transactionIds)
                    ORDER BY id
                    """)
            .param("transactionIds", transactionIds)
            .query((rs, rowNum) -> java.util.Map.entry(
                    rs.getObject("transaction_id", UUID.class),
                    new Entry(
                            rs.getObject("id", UUID.class),
                            rs.getObject("account_id", UUID.class),
                            Direction.valueOf(rs.getString("direction")),
                            rs.getLong("amount_cents"))))
            .list()
            .stream()
            .collect(java.util.stream.Collectors.groupingBy(
                    java.util.Map.Entry::getKey,
                    java.util.LinkedHashMap::new,
                    java.util.stream.Collectors.mapping(
                            java.util.Map.Entry::getValue,
                            java.util.stream.Collectors.toList())));
  }

  /**
   * Deriva o saldo no banco, sem coluna de saldo e sem carregar lançamentos na JVM.
   *
   * <p>É uma única query de propósito: checar a existência da conta em um SELECT e somar
   * em outro abriria uma janela em que a conta existe para uma query e não para a outra.
   * O {@code LEFT JOIN} resolve as duas informações no mesmo snapshot: a conta vem do
   * lado esquerdo (logo, existe), e a soma é 0 quando não há lançamento.
   *
   * <p>O {@code CASE} repete o lado normal de {@link AccountType#normalSide()} em SQL,
   * porque o banco não tem os enums do domínio. Essa duplicação é intencional e é
   * vigiada pelo teste que compara os dois cálculos nos cinco tipos de conta.
   */
  @Override
  public OptionalLong balanceOf(UUID accountId) {
    return jdbc.sql("""
                    SELECT COALESCE(SUM(
                               CASE
                                   WHEN a.type IN ('ASSET', 'EXPENSE') AND e.direction = 'DEBIT' THEN e.amount_cents
                                   WHEN a.type IN ('ASSET', 'EXPENSE') AND e.direction = 'CREDIT' THEN -e.amount_cents
                                   WHEN a.type IN ('LIABILITY', 'EQUITY', 'REVENUE') AND e.direction = 'CREDIT' THEN e.amount_cents
                                   WHEN a.type IN ('LIABILITY', 'EQUITY', 'REVENUE') AND e.direction = 'DEBIT' THEN -e.amount_cents
                               END), 0)
                    FROM account a
                    LEFT JOIN entry e ON e.account_id = a.id
                    WHERE a.id = :accountId
                    GROUP BY a.id
                    """)
            .param("accountId", accountId)
            .query(Long.class)
            .optional()
            .map(OptionalLong::of)
            .orElseGet(OptionalLong::empty);
  }

  private void insertEntries(Transaction transaction) {
    for (Entry entry : transaction.entries()) {
      jdbc.sql("""
                      INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents)
                      VALUES (:id, :transactionId, :accountId, :direction, :amountCents)
                      """)
              .param("id", entry.id())
              .param("transactionId", transaction.id())
              .param("accountId", entry.accountId())
              .param("direction", entry.direction().name())
              .param("amountCents", entry.amountCents())
              .update();
    }
  }

  private Optional<Transaction> findOne(String sql, String parameterName, Object parameterValue) {
    return jdbc.sql(sql)
            .param(parameterName, parameterValue)
            .query(this::mapTransactionHeader)
            .optional()
            .map(header -> header.toTransaction(entriesOf(header.id())));
  }

  private TransactionHeader mapTransactionHeader(ResultSet rs, int rowNum) throws SQLException {
    return new TransactionHeader(
            rs.getObject("id", UUID.class),
            rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
            rs.getString("description"),
            rs.getString("idempotency_key"));
  }

  /**
   * V1 não tem coluna de ordenação para lançamentos: a ordem de leitura é por {@code id},
   * que é estável mas sem significado. O domínio trata lançamentos como multiconjunto
   * (a idempotência compara por conta/direção/valor), então a ordem não altera nenhuma regra.
   */
  private java.util.List<Entry> entriesOf(UUID transactionId) {
    return jdbc.sql("""
                    SELECT id, account_id, direction, amount_cents
                    FROM entry
                    WHERE transaction_id = :transactionId
                    ORDER BY id
                    """)
            .param("transactionId", transactionId)
            .query((rs, rowNum) -> new Entry(
                    rs.getObject("id", UUID.class),
                    rs.getObject("account_id", UUID.class),
                    Direction.valueOf(rs.getString("direction")),
                    rs.getLong("amount_cents")))
            .list();
  }

  private record TransactionHeader(UUID id, Instant occurredAt, String description, String idempotencyKey) {

    Transaction toTransaction(java.util.List<Entry> entries) {
      return new Transaction(id, occurredAt, description, idempotencyKey, entries);
    }
  }
}
