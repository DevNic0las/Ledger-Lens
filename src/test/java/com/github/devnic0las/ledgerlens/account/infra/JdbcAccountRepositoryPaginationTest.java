package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Paginação de contas por deslocamento, contra Postgres real.
 *
 * <p><b>Por que {@code OFFSET} aqui e keyset no extrato.</b> A tabela de contas é pequena e
 * muda raramente — uma conta criada durante a navegação desloca a janela por um item, o que é
 * aceitável. O extrato recebe transação o tempo todo, e ali o deslocamento erraria a página.
 * A escolha é diferente porque o dado é diferente.
 *
 * <p><b>Por que aqui cabe {@code total}.</b> Contar contas é barato; contar o extrato inteiro
 * não é. O {@code COUNT} só entra onde o custo é previsível.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdbcAccountRepositoryPaginationTest {

  @Autowired
  JdbcClient jdbc;

  @Autowired
  AccountRepository repository;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
  }

  @Test
  void pagesInNameCurrencyOrderWithStableBoundaries() {
    for (String name : new String[]{"Aluguel", "Cinema", "Mercado", "Salário", "Transporte"}) {
      repository.save(anAccount(name, AccountType.EXPENSE));
    }

    var first = repository.findPage(0, 2);
    var second = repository.findPage(2, 2);
    var third = repository.findPage(4, 2);

    assertEquals(5, first.total(), "total é o da tabela, não o da página");
    assertEquals(2, first.accounts().size());
    assertEquals("Aluguel", first.accounts().getFirst().name());

    assertEquals("Mercado", second.accounts().getFirst().name());
    assertEquals(1, third.accounts().size(), "a última página pode ser parcial");
    assertEquals(5, third.total());
  }

  /** Página além do fim é vazia, com total preservado: não é 404 nem erro. */
  @Test
  void pageBeyondTheEndIsEmptyWithTheRealTotal() {
    repository.save(anAccount("Mercado", AccountType.EXPENSE));

    var page = repository.findPage(50, 10);

    assertTrue(page.accounts().isEmpty());
    assertEquals(1, page.total());
  }

  /** Tabela vazia: total zero e lista vazia. */
  @Test
  void emptyTableYieldsZeroTotal() {
    var page = repository.findPage(0, 10);

    assertTrue(page.accounts().isEmpty());
    assertEquals(0, page.total());
  }

  /**
   * Ordem estável entre páginas: é a mesma {@code name, currency} da constraint de unicidade.
   * Sem ordenação total, o mesmo item poderia aparecer em duas páginas.
   */
  @Test
  void orderIsTotalEvenWhenNamesRepeatAcrossCurrencies() {
    repository.save(anAccount("Caixa", AccountType.ASSET, "BRL"));
    repository.save(anAccount("Caixa", AccountType.ASSET, "USD"));

    var page = repository.findPage(0, 10);

    assertEquals(2, page.accounts().size());
    assertEquals("BRL", page.accounts().get(0).currency());
    assertEquals("USD", page.accounts().get(1).currency());
  }

  private Account anAccount(String name, AccountType type) {
    return anAccount(name, type, "BRL");
  }

  private Account anAccount(String name, AccountType type, String currency) {
    return new Account(UUID.randomUUID(), name, currency, type);
  }
}
