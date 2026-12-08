package com.github.devnic0las.ledgerlens.ledger.infrastructure;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.ledger.domain.Direction;
import com.github.devnic0las.ledgerlens.ledger.domain.Entry;
import com.github.devnic0las.ledgerlens.ledger.domain.Ledger;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.Transaction;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Saldo em lote para a listagem de contas: uma query para a página inteira, não 1 + N.
 *
 * <p>É o mesmo cálculo de {@link LedgerRepository#balanceOf(UUID)} — a regra do lado normal do
 * {@link AccountType} não é reescrita de forma divergente, e sim compartilhada no SQL do
 * adaptador. O teste de paridade com o domínio cobre os cinco tipos; aqui se prova o contrato
 * do lote: conta sem lançamento vale {@code 0}, tipo do lado crédito funciona e o custo é uma
 * query.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdbcLedgerRepositoryAccountBalancesTest {

  @Autowired
  JdbcClient jdbc;

  @Autowired
  LedgerRepository repository;

  @Autowired
  DataSource dataSource;

  @Autowired
  PlatformTransactionManager transactionManager;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
  }

  /** Cada tipo de conta vem no lote com o saldo escrito à mão no cenário. */
  @Test
  void batchBalancesFollowTheNormalSideOfEveryAccountType() {
    var checking = anAccount("Conta Corrente", "ASSET");
    var expense = anAccount("Despesa", "EXPENSE");
    var card = anAccount("Cartão", "LIABILITY");
    var equity = anAccount("Patrimônio", "EQUITY");
    var revenue = anAccount("Receita", "REVENUE");
    var counterpart = anAccount("Contrapartida", "ASSET");

    post(checking, Direction.DEBIT, 10_000, counterpart);
    post(expense, Direction.DEBIT, 5_000, counterpart);
    post(card, Direction.CREDIT, 8_000, counterpart);
    post(equity, Direction.CREDIT, 4_000, counterpart);
    post(revenue, Direction.CREDIT, 3_000, counterpart);

    var balances = repository.balancesOf(List.of(checking, expense, card, equity, revenue));

    // O mapa vem indexado pelo id da conta; o valor é o saldo no lado normal do tipo.
    assertEquals(10_000, balances.get(checking));
    assertEquals(5_000, balances.get(expense));
    assertEquals(8_000, balances.get(card));
    assertEquals(4_000, balances.get(equity));
    assertEquals(3_000, balances.get(revenue));
  }

  /** Conta sem lançamento tem saldo {@code 0} — não é omitida do mapa. */
  @Test
  void accountWithoutEntriesIsZeroNotNull() {
    var untouched = anAccount("Conta sem lançamentos", "REVENUE");

    var balances = repository.balancesOf(List.of(untouched));

    assertEquals(0, balances.get(untouched), "conta existente sem lançamento vale 0");
    assertTrue(balances.containsKey(untouched));
  }

  /** Saldo do lote é idêntico ao saldo unitário, inclusive negativo. */
  @Test
  void batchMatchesSingleAccountBalanceIncludingNegative() {
    var checking = anAccount("Conta Corrente", "ASSET");
    var counterpart = anAccount("Contrapartida", "ASSET");

    post(checking, Direction.DEBIT, 2_000, counterpart);
    post(checking, Direction.CREDIT, 5_000, counterpart);

    var single = repository.balanceOf(checking).orElseThrow();
    var batch = repository.balancesOf(List.of(checking)).get(checking);

    assertEquals(-3_000, single);
    assertEquals(single, batch);
  }

  /**
   * O lote é uma query só, independente do tamanho da página.
   *
   * <p>O caminho óbvio — chamar {@code balanceOf} por conta — faria 1 + N; com 20 contas seriam
   * 20 idas ao banco. A medição é no {@link DataSource}, a única camada que o adaptador não
   * pode contrariar no comentário.
   */
  @Test
  void batchCostsOneQueryForTheWholePage() {
    var ids = new java.util.ArrayList<UUID>();
    for (int i = 0; i < 20; i++) {
      ids.add(anAccount("Conta " + i, "ASSET"));
    }

    var counting = new CountingDataSource(dataSource);
    var repository = new JdbcLedgerRepository(JdbcClient.create(counting), transactionManager);

    var balances = repository.balancesOf(ids);

    assertEquals(20, balances.size());
    assertEquals(1, counting.prepared(), "saldo da página inteira em uma query, não 1 + N");
  }

  /** Lote vazio não vai ao banco: {@code IN ()} é SQL inválido no Postgres. */
  @Test
  void emptyIdsCostsNoQuery() {
    var counting = new CountingDataSource(dataSource);
    var repository = new JdbcLedgerRepository(JdbcClient.create(counting), transactionManager);

    var balances = repository.balancesOf(List.of());

    assertTrue(balances.isEmpty());
    assertEquals(0, counting.prepared());
  }

  private void post(UUID accountId, Direction direction, long cents, UUID counterpartId) {
    var opposite = direction == Direction.DEBIT ? Direction.CREDIT : Direction.DEBIT;
    repository.save(new Transaction(
            UUID.randomUUID(),
            Instant.now().truncatedTo(ChronoUnit.MICROS),
            "Ajuste",
            UUID.randomUUID().toString(),
            List.of(
                    new Entry(UUID.randomUUID(), accountId, direction, cents),
                    new Entry(UUID.randomUUID(), counterpartId, opposite, cents))));
  }

  private UUID anAccount(String name, String type) {
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, :type, 'BRL')")
            .param("id", id)
            .param("name", name)
            .param("type", type)
            .update();
    return id;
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
}
