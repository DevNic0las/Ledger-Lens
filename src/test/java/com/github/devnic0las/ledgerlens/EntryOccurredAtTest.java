package com.github.devnic0las.ledgerlens;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prova que {@code entry.occurred_at}, a coluna desnormalizada que torna o extrato filtrado por
 * conta rápido, não pode divergir de {@code transaction.occurred_at}.
 *
 * <p><b>Por que o banco preenche, e não a aplicação.</b> Uma coluna que a aplicação tem que
 * lembrar de preencher é uma coluna que vai divergir — no próximo adaptador, num seed, num
 * INSERT manual de teste. Um trigger {@code BEFORE INSERT OR UPDATE} faz a divergência
 * impossível, inclusive para quem escrever SQL à mão. O custo é um trigger por escrita de
 * lançamento, que é exatamente onde a correção importa.
 *
 * <p>JDBC puro de propósito: o alvo é o banco, não o mapeamento.
 */
@Testcontainers
class EntryOccurredAtTest {

  @Container
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

  @BeforeAll
  static void migrate() {
    Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .load()
            .migrate();
  }

  @BeforeEach
  void clean() throws SQLException {
    execute("TRUNCATE TABLE entry, transaction, account");
  }

  /** O INSERT do lançamento não informa a data: o banco copia da transação. */
  @Test
  void entryInheritsTheTransactionInstantOnInsert() throws SQLException {
    var account = anAccount("Mercado");
    var occurredAt = Instant.parse("2026-09-01T12:34:56.789012Z");
    var transaction = aTransaction("chave-1", occurredAt);

    var entryId = anEntry(transaction, account, 1000);

    assertEquals(occurredAt, occurredAtOf(entryId),
            "entry.occurred_at tem que ser cópia exata de transaction.occurred_at");
  }

  /** Se alguém tentar gravar uma data divergente, o banco corrige em vez de aceitar. */
  @Test
  void aDivergentInstantIsOverwrittenByTheTransactionInstant() throws SQLException {
    var account = anAccount("Mercado");
    var occurredAt = Instant.parse("2026-09-02T08:00:00Z");
    var transaction = aTransaction("chave-2", occurredAt);

    var entryId = UUID.randomUUID();
    execute("INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents, occurred_at) "
            + "VALUES ('" + entryId + "','" + transaction + "','" + account + "','DEBIT',1000,"
            + "'2020-01-01T00:00:00Z')");

    assertEquals(occurredAt, occurredAtOf(entryId),
            "valor divergente não pode sobreviver: o banco sobrescreve com o da transação");
  }

  /** UPDATE que tente mudar a data também é corrigido. */
  @Test
  void anUpdateThatChangesTheInstantIsCorrected() throws SQLException {
    var account = anAccount("Mercado");
    var occurredAt = Instant.parse("2026-09-03T09:00:00Z");
    var transaction = aTransaction("chave-3", occurredAt);
    var entryId = anEntry(transaction, account, 1000);

    execute("UPDATE entry SET occurred_at = '2019-01-01T00:00:00Z' WHERE id = '" + entryId + "'");

    assertEquals(occurredAt, occurredAtOf(entryId));
  }

  /** O índice do extrato filtrado existe na forma que o keyset usa. */
  @Test
  void filteredListingIndexExists() throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "SELECT indexdef FROM pg_indexes WHERE tablename = 'entry' AND indexname = ?")) {
      statement.setString(1, "entry_account_occurred_idx");
      try (ResultSet resultSet = statement.executeQuery()) {
        assertTrue(resultSet.next(), "índice entry_account_occurred_idx não existe");
        var definition = resultSet.getString("indexdef");
        assertTrue(definition.contains("account_id"), definition);
        assertTrue(definition.contains("occurred_at"), definition);
        assertTrue(definition.contains("DESC"), definition);
      }
    }
  }

  private Instant occurredAtOf(UUID entryId) throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "SELECT occurred_at FROM entry WHERE id = ?::uuid")) {
      statement.setString(1, entryId.toString());
      try (ResultSet resultSet = statement.executeQuery()) {
        assertTrue(resultSet.next(), "lançamento não encontrado: " + entryId);
        return resultSet.getTimestamp("occurred_at").toInstant();
      }
    }
  }

  private UUID aTransaction(String key, Instant occurredAt) throws SQLException {
    var id = UUID.randomUUID();
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO transaction (id, occurred_at, description, idempotency_key) "
                         + "VALUES (?::uuid, ?, 'teste', ?)")) {
      statement.setString(1, id.toString());
      statement.setTimestamp(2, Timestamp.from(occurredAt.truncatedTo(ChronoUnit.MICROS)));
      statement.setString(3, key);
      statement.executeUpdate();
    }
    return id;
  }

  private UUID anEntry(UUID transaction, UUID account, long cents) throws SQLException {
    var id = UUID.randomUUID();
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents) "
                         + "VALUES (?::uuid, ?::uuid, ?::uuid, 'DEBIT', ?)")) {
      statement.setString(1, id.toString());
      statement.setString(2, transaction.toString());
      statement.setString(3, account.toString());
      statement.setLong(4, cents);
      statement.executeUpdate();
    }
    return id;
  }

  private UUID anAccount(String name) throws SQLException {
    var id = UUID.randomUUID();
    execute("INSERT INTO account (id, name, type, currency) VALUES ('" + id + "','" + name + "','EXPENSE','BRL')");
    return id;
  }

  private static void execute(String sql) throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.executeUpdate();
    }
  }

  private static Connection connection() throws SQLException {
    return DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }
}
