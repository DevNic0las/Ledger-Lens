package com.github.devnic0las.ledgerlens.ledger.infrastructure;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.ledger.domain.Direction;
import com.github.devnic0las.ledgerlens.ledger.domain.Entry;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import com.github.devnic0las.ledgerlens.ledger.domain.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Extrato filtrado por conta, contra Postgres real.
 *
 * <p>O caso que dá o tom é o da transferência interna: uma transação com dois lançamentos na
 * mesma conta apareceria duas vezes numa implementação por linha de {@code entry}. O extrato
 * mostra uma vez, com os dois lançamentos.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdbcLedgerRepositoryAccountListingTest {

  @Autowired
  JdbcClient jdbc;

  @Autowired
  LedgerRepository repository;

  private UUID checking;
  private UUID revenue;
  private UUID savings;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    checking = anAccount("Conta Corrente", "ASSET");
    revenue = anAccount("Conta Receita", "REVENUE");
    savings = anAccount("Poupança", "ASSET");
  }

  /** Só as transações com lançamento na conta pedida; as outras não vazam. */
  @Test
  void listsOnlyTransactionsThatTouchTheAccount() {
    post("da corrente", "k1", 1000, checking, revenue);
    post("da poupança", "k2", 2000, savings, revenue);

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertEquals(1, page.transactions().size());
    assertEquals("da corrente", page.transactions().getFirst().description());
  }

  /**
   * Transferência com dois lançamentos na mesma conta aparece uma vez, com os dois.
   *
   * <p>É a garantia que separa "extrato" de "lista de lançamentos": contar a mesma transação
   * duas vezes quebraria o saldo de quem somar a página.
   */
  @Test
  void aTransactionWithTwoEntriesInTheSameAccountAppearsOnce() {
    var id = UUID.randomUUID();
    var when = Instant.parse("2026-10-01T10:00:00Z");
    insert(id, "transferência interna", "k1", when, List.of(
            new Entry(UUID.randomUUID(), checking, Direction.DEBIT, 500),
            new Entry(UUID.randomUUID(), checking, Direction.CREDIT, 500)));

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertEquals(1, page.transactions().size(), "a transação não pode aparecer duas vezes");
    assertEquals(2, page.transactions().getFirst().entries().size(),
            "todos os lançamentos vêm, inclusive o da outra ponta");
  }

  /** A transação aparece com todos os lançamentos, não só os da conta filtrada. */
  @Test
  void theTransactionCarriesEveryEntryNotJustTheFilteredOne() {
    post("pix", "k1", 1000, checking, revenue);

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertEquals(2, page.transactions().getFirst().entries().size());
    assertEquals(1000, page.transactions().getFirst().entries().stream()
            .mapToLong(Entry::amountCents).sum() / 2);
  }

  /** Ordem é a mesma do extrato global: mais recente primeiro. */
  @Test
  void ordersNewestFirstWithinTheAccount() {
    var base = Instant.parse("2026-10-02T10:00:00Z");
    post("antiga", "k1", 100, checking, revenue, base);
    post("recente", "k2", 200, checking, revenue, base.plusSeconds(60));

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertEquals(List.of("recente", "antiga"),
            page.transactions().stream().map(Transaction::description).toList());
  }

  /** Conta sem lançamento devolve página vazia, não erro. */
  @Test
  void accountWithoutTransactionsYieldsAnEmptyPage() {
    post("outra conta", "k1", 100, savings, revenue);

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertTrue(page.transactions().isEmpty());
    assertNull(page.nextCursor());
  }

  /**
   * Paginação completa dentro da conta, sem repetir nem pular.
   *
   * <p>O teste também garante que o keyset atravessa a fronteira de conta: o cursor carrega
   * {@code (occurred_at, id)} e o filtro é reaplicado a cada página.
   */
  @Test
  void walksTheAccountListingWithoutRepeatingOrSkipping() {
    var base = Instant.parse("2026-10-03T10:00:00Z");
    for (int i = 1; i <= 7; i++) {
      post("t" + i, "k" + i, 100, checking, revenue, base.plusSeconds(i));
    }
    // Ruído em outra conta, entremeado no tempo: não pode entrar no extrato filtrado.
    for (int i = 1; i <= 7; i++) {
      post("ruido" + i, "r" + i, 100, savings, revenue, base.plusSeconds(i).plusMillis(500));
    }

    var seen = new ArrayList<String>();
    var cursor = ListingCursor.first();
    int pages = 0;
    while (true) {
      var page = repository.listByAccount(checking, cursor, 3);
      page.transactions().forEach(t -> seen.add(t.description()));
      pages++;
      if (!page.hasMore()) {
        break;
      }
      cursor = page.nextCursor();
      assertTrue(pages < 10, "paginação não terminou");
    }

    assertEquals(List.of("t7", "t6", "t5", "t4", "t3", "t2", "t1"), seen);
    assertEquals(3, pages);
  }

  /** Inserção mais nova na mesma conta entre páginas não desloca a janela. */
  @Test
  void aNewerTransactionInTheAccountDoesNotShiftTheWindow() {
    var base = Instant.parse("2026-10-04T10:00:00Z");
    for (int i = 1; i <= 4; i++) {
      post("t" + i, "k" + i, 100, checking, revenue, base.plusSeconds(i));
    }

    var first = repository.listByAccount(checking, ListingCursor.first(), 2);
    assertEquals(List.of("t4", "t3"),
            first.transactions().stream().map(Transaction::description).toList());

    post("t5", "k5", 100, checking, revenue, base.plusSeconds(30));

    var second = repository.listByAccount(checking, first.nextCursor(), 2);
    assertEquals(List.of("t2", "t1"),
            second.transactions().stream().map(Transaction::description).toList());
  }

  /**
   * Página completa mesmo com MUITOS lançamentos da mesma conta por transação.
   *
   * <p>Este é o teste que a heurística de fator de busca não passava: com 10 lançamentos por
   * transação, buscar apenas alguns múltiplos do limite devolvia menos itens do que a página,
   * e o cliente concluiria que o extrato acabou. A deduplicação agora acontece no SQL, e o
   * LIMIT é aplicado sobre transações distintas — a página sai sempre completa.
   */
  @Test
  void manyEntriesPerTransactionStillFillThePage() {
    var base = Instant.parse("2026-10-05T10:00:00Z");
    // 10 lançamentos na MESMA conta por transação — bem acima do antigo fator 4.
    for (int i = 1; i <= 6; i++) {
      var entries = new java.util.ArrayList<Entry>();
      for (int j = 0; j < 10; j++) {
        entries.add(new Entry(UUID.randomUUID(), checking, Direction.DEBIT, 10));
      }
      entries.add(new Entry(UUID.randomUUID(), revenue, Direction.CREDIT, 100));
      insert(UUID.randomUUID(), "t" + i, "k" + i, base.plusSeconds(i), entries);
    }

    var page = repository.listByAccount(checking, ListingCursor.first(), 3);

    assertEquals(3, page.transactions().size(),
            "dez lançamentos por transação não podem encolher a página");
    assertEquals(List.of("t6", "t5", "t4"),
            page.transactions().stream().map(Transaction::description).toList());
    assertTrue(page.hasMore(), "ainda há t3, t2 e t1");
  }

  /**
   * Varredura completa com muitos lançamentos por transação: nenhum item repetido ou perdido.
   *
   * <p>Prova que a deduplicação no SQL não descarta uma transação inteira por engano — o risco
   * de deduplicar antes do LIMIT é justamente cortar o conjunto errado.
   */
  @Test
  void walksTheWholeAccountListingWithTenEntriesPerTransaction() {
    var base = Instant.parse("2026-10-06T10:00:00Z");
    for (int i = 1; i <= 7; i++) {
      var entries = new java.util.ArrayList<Entry>();
      for (int j = 0; j < 10; j++) {
        entries.add(new Entry(UUID.randomUUID(), checking, Direction.DEBIT, 10));
      }
      entries.add(new Entry(UUID.randomUUID(), revenue, Direction.CREDIT, 100));
      insert(UUID.randomUUID(), "t" + i, "k" + i, base.plusSeconds(i), entries);
    }

    var seen = new ArrayList<String>();
    var cursor = ListingCursor.first();
    int pages = 0;
    while (true) {
      var page = repository.listByAccount(checking, cursor, 2);
      page.transactions().forEach(t -> seen.add(t.description()));
      pages++;
      if (!page.hasMore()) {
        break;
      }
      cursor = page.nextCursor();
      assertTrue(pages < 10, "paginação não terminou");
    }

    assertEquals(List.of("t7", "t6", "t5", "t4", "t3", "t2", "t1"), seen,
            "nenhuma transação pode ser repetida ou perdida");
    assertEquals(4, pages, "7 itens em páginas de 2 dão 4 páginas");
  }

  /** A última página de um extrato filtrado não oferece cursor. */
  @Test
  void theLastFilteredPageHasNoCursor() {
    var base = Instant.parse("2026-10-07T10:00:00Z");
    for (int i = 1; i <= 3; i++) {
      post("t" + i, "k" + i, 100, checking, revenue, base.plusSeconds(i));
    }

    var page = repository.listByAccount(checking, ListingCursor.first(), 10);

    assertEquals(3, page.transactions().size());
    assertNull(page.nextCursor());
    assertFalse(page.hasMore());
  }

  private void post(String description, String key, long cents, UUID debit, UUID credit) {
    post(description, key, cents, debit, credit,
            Instant.parse("2026-10-01T10:00:00Z").plusSeconds(key.hashCode() & 0xFFFF));
  }

  private void post(String description, String key, long cents, UUID debit, UUID credit,
                    Instant occurredAt) {
    insert(UUID.randomUUID(), description, key, occurredAt, List.of(
            new Entry(UUID.randomUUID(), debit, Direction.DEBIT, cents),
            new Entry(UUID.randomUUID(), credit, Direction.CREDIT, cents)));
  }

  private void insert(UUID transactionId, String description, String key, Instant occurredAt,
                      List<Entry> entries) {
    jdbc.sql("INSERT INTO transaction (id, occurred_at, description, idempotency_key) "
                    + "VALUES (:id, :occurredAt, :description, :key)")
            .param("id", transactionId)
            .param("occurredAt", Timestamp.from(occurredAt))
            .param("description", description)
            .param("key", key)
            .update();
    for (var entry : entries) {
      jdbc.sql("INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents) "
                      + "VALUES (:id, :transactionId, :accountId, :direction, :amountCents)")
              .param("id", entry.id())
              .param("transactionId", transactionId)
              .param("accountId", entry.accountId())
              .param("direction", entry.direction().name())
              .param("amountCents", entry.amountCents())
              .update();
    }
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
}
