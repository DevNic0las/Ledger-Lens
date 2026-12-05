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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prova o extrato paginado contra um Postgres real.
 *
 * <p>As transações são inseridas com {@code occurred_at} controlado, e não pelo serviço, porque
 * o fluxo de produção usa {@code Instant.now()}: ordenar por um relógio que não se controla
 * tornaria o teste dependente de tempo. Aqui o que se prova é a ordenação e o corte, não a
 * geração do instante.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdbcLedgerRepositoryListingTest {

  @Autowired
  JdbcClient jdbc;

  @Autowired
  LedgerRepository repository;

  private UUID checking;
  private UUID revenue;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    checking = anAccount("Conta Corrente", "ASSET");
    revenue = anAccount("Conta Receita", "REVENUE");
  }

  /** O extrato começa pela mais recente: é o que o cliente espera de um histórico. */
  @Test
  void listsNewestFirst() {
    post("antiga", "k1", Instant.parse("2026-01-01T10:00:00Z"));
    post("meio", "k2", Instant.parse("2026-01-02T10:00:00Z"));
    post("recente", "k3", Instant.parse("2026-01-03T10:00:00Z"));

    var page = repository.list(ListingCursor.first(), 10);

    assertEquals(List.of("recente", "meio", "antiga"),
            page.transactions().stream().map(Transaction::description).toList());
  }

  /**
   * Empate no instante: a ordenação tem que ser total, senão a mesma linha pode aparecer em
   * duas páginas. O desempate é o id, e o teste fixa que ele decide — não a ordem de inserção.
   */
  @Test
  void breaksInstantTiesByIdSoOrderingIsTotal() {
    var shared = Instant.parse("2026-02-01T12:00:00Z");
    var first = post("a", "k1", shared);
    var second = post("b", "k2", shared);

    var page = repository.list(ListingCursor.first(), 10);

    assertEquals(2, page.transactions().size());
    // DESC por id: o maior id textual vem primeiro. Comparação por texto, não por sinal de UUID.
    var expected = first.id().toString().compareTo(second.id().toString()) > 0
            ? List.of("a", "b")
            : List.of("b", "a");
    assertEquals(expected, page.transactions().stream().map(Transaction::description).toList());
  }

  /** A página respeita o limite pedido. */
  @Test
  void respectsTheLimit() {
    for (int i = 1; i <= 5; i++) {
      post("t" + i, "k" + i, Instant.parse("2026-03-01T10:00:00Z").plusSeconds(i));
    }

    assertEquals(2, repository.list(ListingCursor.first(), 2).transactions().size());
  }

  /**
   * O caminho completo: pagina até o fim sem repetir nem pular.
   *
   * <p>É o teste que justifica o keyset. Uma paginação por {@code OFFSET} passaria nos testes
   * anteriores e falharia aqui se houvesse inserção no meio — o cenário de produção.
   */
  @Test
  void walksTheWholeListingWithoutRepeatingOrSkipping() {
    var base = Instant.parse("2026-04-01T10:00:00Z");
    for (int i = 1; i <= 7; i++) {
      post("t" + i, "k" + i, base.plusSeconds(i));
    }

    var seen = new ArrayList<String>();
    var cursor = ListingCursor.first();
    int pages = 0;
    while (true) {
      var page = repository.list(cursor, 3);
      page.transactions().forEach(t -> seen.add(t.description()));
      pages++;
      if (!page.hasMore()) {
        break;
      }
      cursor = page.nextCursor();
      assertTrue(pages < 10, "paginação não terminou: possível cursor que não avança");
    }

    assertEquals(List.of("t7", "t6", "t5", "t4", "t3", "t2", "t1"), seen);
    assertEquals(3, pages, "7 itens em páginas de 3 dão 3 páginas");
  }

  /**
   * Insersão de transação mais recente entre duas páginas não desloca a janela.
   *
   * <p>Este é o motivo de o extrato não usar {@code OFFSET}: com deslocamento, a linha nova
   * empurraria tudo e a segunda página repetiria um item. O keyset continua de onde parou.
   */
  @Test
  void aNewerTransactionInsertedBetweenPagesDoesNotShiftTheWindow() {
    var base = Instant.parse("2026-05-01T10:00:00Z");
    for (int i = 1; i <= 4; i++) {
      post("t" + i, "k" + i, base.plusSeconds(i));
    }

    var firstPage = repository.list(ListingCursor.first(), 2);
    assertEquals(List.of("t4", "t3"),
            firstPage.transactions().stream().map(Transaction::description).toList());

    // Chega uma transação mais nova que todas — o caso que quebraria OFFSET.
    post("t5", "k5", base.plusSeconds(10));

    var secondPage = repository.list(firstPage.nextCursor(), 2);
    assertEquals(List.of("t2", "t1"),
            secondPage.transactions().stream().map(Transaction::description).toList(),
            "a inserção concorrente não pode repetir nem pular item da página seguinte");
  }

  /** A última página termina com cursor nulo, e a página seguinte à última é vazia. */
  @Test
  void lastPageHasNoNextCursor() {
    post("única", "k1", Instant.parse("2026-06-01T10:00:00Z"));

    var page = repository.list(ListingCursor.first(), 10);

    assertEquals(1, page.transactions().size());
    assertNull(page.nextCursor());
    assertFalse(page.hasMore());
  }

  /** Lista vazia é uma página vazia sem próxima — não é erro nem 404. */
  @Test
  void emptyLedgerYieldsEmptyPageWithoutNextCursor() {
    var page = repository.list(ListingCursor.first(), 10);

    assertTrue(page.transactions().isEmpty());
    assertNull(page.nextCursor());
  }

  private Transaction post(String description, String key, Instant occurredAt) {
    var id = UUID.randomUUID();
    var entries = List.of(
            new Entry(UUID.randomUUID(), checking, Direction.DEBIT, 1000),
            new Entry(UUID.randomUUID(), revenue, Direction.CREDIT, 1000));
    // Inserção direta com occurred_at controlado: o serviço usa Instant.now(), que não se
    // controla num teste determinístico.
    jdbc.sql("INSERT INTO transaction (id, occurred_at, description, idempotency_key) "
                    + "VALUES (:id, :occurredAt, :description, :key)")
            .param("id", id)
            .param("occurredAt", Timestamp.from(occurredAt.truncatedTo(ChronoUnit.MICROS)))
            .param("description", description)
            .param("key", key)
            .update();
    for (var entry : entries) {
      jdbc.sql("INSERT INTO entry (id, transaction_id, account_id, direction, amount_cents) "
                      + "VALUES (:id, :transactionId, :accountId, :direction, :amountCents)")
              .param("id", entry.id())
              .param("transactionId", id)
              .param("accountId", entry.accountId())
              .param("direction", entry.direction().name())
              .param("amountCents", entry.amountCents())
              .update();
    }
    return new Transaction(id, occurredAt, description, key, entries);
  }

  private UUID anAccount(String name, String type) {
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, :type, :currency)")
            .param("id", id)
            .param("name", name)
            .param("type", type)
            .param("currency", "BRL")
            .update();
    return id;
  }
}
