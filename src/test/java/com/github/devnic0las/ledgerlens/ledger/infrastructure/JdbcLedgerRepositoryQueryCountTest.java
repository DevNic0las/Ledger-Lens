package com.github.devnic0las.ledgerlens.ledger.infrastructure;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mede quantas idas ao banco o extrato faz.
 *
 * <p>O teste anterior ({@code JdbcLedgerRepositoryListingTest}) prova o comportamento — ordem,
 * keyset, página vazia. Este prova o <b>custo</b>: o adaptador não pode cair no N+1 de carregar
 * lançamentos transação por transação. A medição é feita no {@link DataSource}, contando
 * {@code prepareStatement}, porque é a única camada que o adaptador não pode "prometer" no
 * comentário e violar no código.
 *
 * <p>O repositório é construído à mão, com o {@code JdbcClient} embrulhado, para não depender
 * do bean instrumentado do contexto.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdbcLedgerRepositoryQueryCountTest {

  @Autowired
  DataSource realDataSource;

  @Autowired
  JdbcClient realJdbcClient;

  @Autowired
  PlatformTransactionManager transactionManager;

  private UUID checking;
  private UUID revenue;

  @BeforeEach
  void setUp() {
    realJdbcClient.sql("TRUNCATE TABLE entry, transaction, account").update();
    checking = anAccount("Conta Corrente", "ASSET");
    revenue = anAccount("Conta Receita", "REVENUE");
  }

  /**
   * Uma página cheia custa exatamente duas queries: cabeçalhos e lançamentos.
   *
   * <p>Com 25 transações, o caminho N+1 faria 1 + 25 = 26. O assert é {@code < 5} em vez de
   * {@code == 2} para não fixar o número se uma futura leitura barata entrar — mas 26 falharia
   * ruidosamente, que é o ponto.
   */
  @Test
  void fullPageCostsTwoQueriesInsteadOfOnePerTransaction() {
    var base = Instant.parse("2026-08-01T10:00:00Z");
    for (int i = 1; i <= 25; i++) {
      post("t" + i, "k" + i, base.plusSeconds(i));
    }

    var counting = new CountingDataSource(realDataSource);
    var repository = new JdbcLedgerRepository(
            JdbcClient.create(counting), transactionManager);

    var page = repository.list(ListingCursor.first(), 25);

    assertEquals(25, page.transactions().size());
    assertEquals(2, counting.prepared(),
            "cabeçalhos + lançamentos da página; N+1 faria 26");
    assertTrue(page.transactions().stream().allMatch(t -> t.entries().size() == 2),
            "a query única precisa trazer os lançamentos de todas as transações da página");
  }

  /** Página vazia não pede lançamentos: o {@code IN ()} seria inválido, então nem vai ao banco. */
  @Test
  void emptyPageCostsOneQuery() {
    var counting = new CountingDataSource(realDataSource);
    var repository = new JdbcLedgerRepository(JdbcClient.create(counting), transactionManager);

    var page = repository.list(ListingCursor.first(), 25);

    assertTrue(page.transactions().isEmpty());
    assertEquals(1, counting.prepared(), "sem cabeçalhos, não há lançamentos a buscar");
  }

  /** Conta os {@code prepareStatement} que passam pelo datasource. */
  private static final class CountingDataSource extends DelegatingDataSource {

    private final AtomicInteger prepared = new AtomicInteger();

    CountingDataSource(DataSource delegate) {
      super(delegate);
    }

    int prepared() {
      return prepared.get();
    }

    @Override
    public Connection getConnection() throws SQLException {
      return counting(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
      return counting(super.getConnection(username, password));
    }

    private Connection counting(Connection connection) {
      return (Connection) java.lang.reflect.Proxy.newProxyInstance(
              Connection.class.getClassLoader(),
              new Class<?>[]{Connection.class},
              (proxy, method, args) -> {
                if (method.getName().startsWith("prepareStatement")
                        || method.getName().equals("prepareCall")) {
                  prepared.incrementAndGet();
                }
                try {
                  return method.invoke(connection, args);
                } catch (java.lang.reflect.InvocationTargetException target) {
                  throw target.getCause();
                }
              });
    }
  }

  private void post(String description, String key, Instant occurredAt) {
    var id = UUID.randomUUID();
    realJdbcClient.sql("INSERT INTO transaction (id, occurred_at, description, idempotency_key) "
                    + "VALUES (:id, :occurredAt, :description, :key)")
            .param("id", id)
            .param("occurredAt", Timestamp.from(occurredAt))
            .param("description", description)
            .param("key", key)
            .update();
    for (var account : new UUID[]{checking, revenue}) {
      realJdbcClient.sql("INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents) "
                      + "VALUES (:id, :transactionId, :accountId, :direction, :amountCents)")
              .param("id", UUID.randomUUID())
              .param("transactionId", id)
              .param("accountId", account)
              .param("direction", account.equals(checking) ? "DEBIT" : "CREDIT")
              .param("amountCents", 1000)
              .update();
    }
  }

  private UUID anAccount(String name, String type) {
    var id = UUID.randomUUID();
    realJdbcClient.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, :type, :currency)")
            .param("id", id)
            .param("name", name)
            .param("type", type)
            .param("currency", "BRL")
            .update();
    return id;
  }
}
