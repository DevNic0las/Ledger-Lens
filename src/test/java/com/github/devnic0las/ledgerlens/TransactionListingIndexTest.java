package com.github.devnic0las.ledgerlens;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prova que o extrato tem índice para a ordenação que ele usa.
 *
 * <p>Sem índice em {@code occurred_at}, o {@code GET /transactions} ordenado por data é
 * varredura completa seguida de sort em toda página. O teste olha o catálogo do Postgres, e
 * não o SQL do adaptador, porque o que se quer garantir é que o <i>banco</i> tem o caminho de
 * acesso — a query pode mudar, o índice tem que sobreviver.
 */
@Testcontainers
class TransactionListingIndexTest {

  @Container
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

  @BeforeAll
  static void migrate() {
    Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .load()
            .migrate();
  }

  /**
   * A ordenação do extrato é {@code occurred_at DESC, id DESC}. O keyset compara a dupla, então
   * o índice precisa cobrir a dupla na mesma ordem — índice só em {@code occurred_at} ainda
   * obrigaria o Postgres a ordenar por {@code id} dentro de cada empate.
   */
  @Test
  void transactionHasIndexForTheListingOrder() throws SQLException {
    var definition = indexDefinition("transaction_occurred_at_id_idx");

    assertTrue(definition.contains("occurred_at"),
            "o índice do extrato precisa cobrir occurred_at, veio: " + definition);
    assertTrue(definition.contains("id"),
            "o índice do extrato precisa cobrir id como desempate, veio: " + definition);
  }

  /** Ordem descendente no índice: é assim que o keyset pagina, sem sort extra. */
  @Test
  void listingIndexIsOrderedDescendingLikeTheKeyset() throws SQLException {
    var definition = indexDefinition("transaction_occurred_at_id_idx");

    assertTrue(definition.contains("DESC"),
            "o keyset pagina em ordem descendente, o índice precisa nascer assim: " + definition);
  }

  /** O planner tem que conseguir usar o índice para o predicado do keyset. */
  @Test
  void keysetPredicateUsesTheListingIndex() throws SQLException {
    var plan = explainOf("""
            SELECT id, occurred_at, description
            FROM transaction
            WHERE (occurred_at, id) < (now(), '00000000-0000-0000-0000-000000000000'::uuid)
            ORDER BY occurred_at DESC, id DESC
            LIMIT 50
            """);

    assertTrue(plan.contains("transaction_occurred_at_id_idx"),
            "o caminho do keyset deveria usar o índice do extrato, plano veio:\n" + plan);
  }

  private String indexDefinition(String indexName) throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "SELECT indexdef FROM pg_indexes WHERE tablename = 'transaction' AND indexname = ?")) {
      statement.setString(1, indexName);
      try (ResultSet resultSet = statement.executeQuery()) {
        assertEquals(true, resultSet.next(),
                "índice " + indexName + " não existe em transaction");
        return resultSet.getString("indexdef");
      }
    }
  }

  private String explainOf(String sql) throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement("EXPLAIN " + sql);
         ResultSet resultSet = statement.executeQuery()) {
      var plan = new StringBuilder();
      while (resultSet.next()) {
        plan.append(resultSet.getString(1)).append('\n');
      }
      return plan.toString();
    }
  }

  private static Connection connection() throws SQLException {
    return DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }
}
