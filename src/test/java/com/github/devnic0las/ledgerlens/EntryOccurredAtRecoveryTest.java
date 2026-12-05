package com.github.devnic0las.ledgerlens;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prova que o script {@code docs/scripts/check-entry-occurred-at.sql} detecta e corrige a
 * divergência causada por restauração com triggers desabilitados.
 *
 * <p><b>Por que testar isto.</b> O cenário real — {@code pg_restore} com
 * {@code session_replication_role = replica} — não roda os triggers de usuário, e o
 * {@code entry.occurred_at} pode entrar divergente. Um script operacional que ninguém executa
 * é documentação, e documentação sozinha não corrige dado. Aqui o script é executado contra um
 * Postgres real, no mesmo formato em que será usado na operação.
 *
 * <p><b>Como o script é executado.</b> O arquivo é lido do repositório e enviado ao Postgres
 * como um único comando, do mesmo jeito que {@code psql -f} faz. As variáveis de {@code psql}
 * ({@code :repair}) são substituídas aqui, porque o JDBC não as interpreta.
 */
@Testcontainers
class EntryOccurredAtRecoveryTest {

  private static final Path SCRIPT = Path.of("docs/scripts/check-entry-occurred-at.sql");

  @Container
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

  @BeforeAll
  static void migrate() throws IOException {
    Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .load()
            .migrate();
    assertTrue(Files.exists(SCRIPT), "script operacional não encontrado em " + SCRIPT.toAbsolutePath());
  }

  @BeforeEach
  void clean() throws SQLException {
    execute("TRUNCATE TABLE entry, transaction, account");
  }

  /** Simula a restauração: corrompe com o trigger desligado, exatamente como um dump faria. */
  @Test
  void detectsDivergenceCreatedWithTriggersDisabled() throws SQLException {
    var account = anAccount("Mercado");
    var transaction = aTransaction("chave-1", Instant.parse("2026-11-01T10:00:00Z"));
    anEntry(transaction, account, "2026-11-01T10:00:00Z");
    corruptWithTriggerDisabled(transaction, account);

    var before = divergentCount();
    assertEquals(1, before, "a corrupção precisa ser real antes do teste valer");

    var output = runScript(false);

    assertTrue(output.contains("divergentes_antes"), output);
    assertTrue(output.contains("divergentes_depois"), output);
    assertEquals(1, divergentCount(),
            "o modo de verificação NÃO pode corrigir nada");
  }

  /** Com {@code repair=1}, corrige exatamente as divergentes e valida depois. */
  @Test
  void repairsOnlyTheDivergentRowsAndLeavesTheRestAlone() throws SQLException {
    var account = anAccount("Mercado");
    var transaction = aTransaction("chave-1", Instant.parse("2026-11-02T10:00:00Z"));
    var correctEntry = anEntry(transaction, account, "2026-11-02T10:00:00Z");
    var corruptedEntry = corruptWithTriggerDisabled(transaction, account);

    assertEquals(1, divergentCount());

    runScript(true);

    assertEquals(0, divergentCount(), "depois da reparação não pode sobrar divergência");
    assertEquals(Instant.parse("2026-11-02T10:00:00Z"), occurredAtOf(corruptedEntry));
    assertEquals(Instant.parse("2026-11-02T10:00:00Z"), occurredAtOf(correctEntry),
            "a linha que já estava certa não pode ser tocada");
  }

  /** Idempotência: rodar de novo sem divergência não altera nada. */
  @Test
  void repairingTwiceIsIdempotent() throws SQLException {
    var account = anAccount("Mercado");
    var transaction = aTransaction("chave-1", Instant.parse("2026-11-03T10:00:00Z"));
    var entry = corruptWithTriggerDisabled(transaction, account);

    runScript(true);
    var afterFirst = occurredAtOf(entry);
    runScript(true);
    var afterSecond = occurredAtOf(entry);

    assertEquals(afterFirst, afterSecond, "a segunda execução não pode mudar o valor");
    assertEquals(0, divergentCount());
  }

  /**
   * O guarda-corpo aborta quando a reparação não consegue corrigir tudo.
   *
   * <p>O cenário é realista: um trigger que reescreve {@code occurred_at} depois do UPDATE
   * (por exemplo, uma regra local de arredondamento) faz o script "corrigir" em loop sem
   * nunca convergir. Sem o guarda-corpo, a operação commitaria metade da correção e o
   * operador acharia que o banco está consistente.
   *
   * <p>Para conseguir rodar o UPDATE sem que o trigger de sincronização da V4 também dispare,
   * o trigger original é removido antes e o de sabotagem entra no lugar — e os dois são
   * restaurados no {@code finally}, para não vazar estado entre testes.
   */
  @Test
  void abortsWhenDivergenceRemainsAfterRepair() throws SQLException {
    var account = anAccount("Mercado");
    var transaction = aTransaction("chave-1", Instant.parse("2026-11-04T10:00:00Z"));
    anEntry(transaction, account, "2026-11-04T10:00:00Z");
    corruptWithTriggerDisabled(transaction, account);

    execute("DROP TRIGGER entry_sync_occurred_at ON entry");
    // Trigger que sempre devolve a data errada: a reparação nunca converge.
    execute("""
            CREATE OR REPLACE FUNCTION sabotage_occurred_at() RETURNS TRIGGER AS $$
            BEGIN
                NEW.occurred_at := '1990-01-01T00:00:00Z'::timestamptz;
                RETURN NEW;
            END;
            $$ LANGUAGE plpgsql
            """);
    execute("""
            CREATE TRIGGER sabotage_occurred_at_trigger
                BEFORE UPDATE ON entry
                FOR EACH ROW EXECUTE FUNCTION sabotage_occurred_at()
            """);

    var failed = false;
    try {
      runScript(true);
    } catch (SQLException expected) {
      failed = true;
      assertTrue(expected.getMessage().contains("divergentes"),
              "a falha precisa apontar a divergência restante: " + expected.getMessage());
    } finally {
      execute("DROP TRIGGER IF EXISTS sabotage_occurred_at_trigger ON entry");
      execute("DROP FUNCTION IF EXISTS sabotage_occurred_at()");
      execute("""
              CREATE TRIGGER entry_sync_occurred_at
                  BEFORE INSERT OR UPDATE OF transaction_id, occurred_at ON entry
                  FOR EACH ROW EXECUTE FUNCTION entry_sync_occurred_at()
              """);
    }

    assertTrue(failed, "o script precisa abortar quando a reparação não resolve");
    assertEquals(1, divergentCount(), "e nada pode ter sido commitado");
  }

  /**
   * Executa o script como um comando único, do jeito que {@code psql -f} faria.
   *
   * <p>As diretivas de {@code psql} ({@code \echo}, {@code \if}, {@code \set}) não são SQL:
   * são removidas aqui, e o condicional de {@code repair} é resolvido em Java. O que roda no
   * banco é exatamente o SQL do arquivo — a parte que importa.
   */
  private String runScript(boolean repair) throws SQLException {
    String raw;
    try {
      raw = Files.readString(SCRIPT, StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new IllegalStateException("não foi possível ler " + SCRIPT, exception);
    }

    var sql = new StringBuilder();
    boolean skipping = false;
    for (String line : raw.split("\n")) {
      var trimmed = line.strip();
      if (trimmed.startsWith("\\if :{?repair}")) {
        continue;
      }
      if (trimmed.startsWith("\\if :repair")) {
        skipping = !repair;
        continue;
      }
      if (trimmed.startsWith("\\endif")) {
        skipping = false;
        continue;
      }
      if (trimmed.startsWith("\\echo") || trimmed.startsWith("\\set")) {
        continue;
      }
      if (!skipping) {
        sql.append(line).append('\n');
      }
    }

    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(sql.toString())) {
      statement.execute();
    }
    return sql.toString();
  }

  private long divergentCount() throws SQLException {
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "SELECT count(*) FROM entry e JOIN transaction t ON t.id = e.transaction_id "
                         + "WHERE e.occurred_at IS DISTINCT FROM t.occurred_at");
         ResultSet resultSet = statement.executeQuery()) {
      resultSet.next();
      return resultSet.getLong(1);
    }
  }

  /**
   * Insere um lançamento com data divergente e o trigger desligado — o que uma restauração
   * com {@code session_replication_role = replica} faria.
   */
  private UUID corruptWithTriggerDisabled(UUID transaction, UUID account) throws SQLException {
    var id = UUID.randomUUID();
    try (Connection connection = connection()) {
      try (PreparedStatement disable = connection.prepareStatement(
              "SET session_replication_role = replica")) {
        disable.execute();
      }
      try (PreparedStatement insert = connection.prepareStatement(
              "INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents, occurred_at) "
                      + "VALUES (?::uuid, ?::uuid, ?::uuid, 'DEBIT', 100, '1995-05-05T05:05:05Z')")) {
        insert.setString(1, id.toString());
        insert.setString(2, transaction.toString());
        insert.setString(3, account.toString());
        insert.executeUpdate();
      }
      try (PreparedStatement enable = connection.prepareStatement(
              "SET session_replication_role = origin")) {
        enable.execute();
      }
    }
    return id;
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
      statement.setTimestamp(2, Timestamp.from(occurredAt));
      statement.setString(3, key);
      statement.executeUpdate();
    }
    return id;
  }

  private UUID anEntry(UUID transaction, UUID account, String occurredAt) throws SQLException {
    var id = UUID.randomUUID();
    try (Connection connection = connection();
         PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents) "
                         + "VALUES (?::uuid, ?::uuid, ?::uuid, 'DEBIT', 100)")) {
      statement.setString(1, id.toString());
      statement.setString(2, transaction.toString());
      statement.setString(3, account.toString());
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
