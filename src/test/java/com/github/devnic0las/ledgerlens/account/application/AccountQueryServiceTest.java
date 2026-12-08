package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import com.github.devnic0las.ledgerlens.ledger.domain.Direction;
import com.github.devnic0las.ledgerlens.ledger.domain.Entry;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Leitura de contas pela camada de aplicação. A regra de "não existe" é a mesma da leitura de
 * saldo: ausência explícita vira {@link AccountNotFoundException}, nunca uma falha genérica.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AccountQueryServiceTest {

  @Autowired
  JdbcClient jdbc;

  @Autowired
  AccountQueryService service;

  @Autowired
  AccountRepository accountRepository;

  @Autowired
  LedgerRepository ledgerRepository;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
  }

  @Test
  void findsAnExistingAccount() {
    var account = anAccount("Conta Corrente", "BRL", AccountType.ASSET);

    assertEquals(account, service.findById(account.id()));
  }

  @Test
  void unknownAccountThrowsNotFound() {
    var unknown = UUID.randomUUID();

    var exception = assertThrows(AccountNotFoundException.class, () -> service.findById(unknown));

    assertEquals(unknown, exception.accountId());
  }

  @Test
  void listsEveryAccount() {
    var checking = anAccount("Conta Corrente", "BRL", AccountType.ASSET);
    var revenue = anAccount("Conta Receita", "USD", AccountType.REVENUE);

    var all = service.findAll();

    assertEquals(2, all.size());
    assertTrue(all.containsAll(java.util.List.of(checking, revenue)));
  }

  @Test
  void returnsEmptyListWhenThereIsNoAccount() {
    assertTrue(service.findAll().isEmpty());
  }

  /**
   * O saldo do item da listagem é o mesmo saldo derivado de {@code /balance}, composto na
   * aplicação: a página vem da porta de contas e os saldos de uma leitura em lote do ledger.
   */
  @Test
  void pageWithBalancesComposesAccountsAndTheirDerivedBalances() {
    var checking = anAccount("Conta Corrente", "BRL", AccountType.ASSET);
    var revenue = anAccount("Conta Receita", "BRL", AccountType.REVENUE);
    post(checking.id(), revenue.id(), 10_000);

    var page = service.findPageWithBalances(0, 50);

    assertEquals(2, page.total());
    var byId = page.items().stream().collect(java.util.stream.Collectors.toMap(
            item -> item.account().id(), com.github.devnic0las.ledgerlens.account.application.AccountWithBalance::balanceCents));
    assertEquals(10_000, byId.get(checking.id()));
    assertEquals(10_000, byId.get(revenue.id()));
  }

  /** Conta sem lançamento aparece com saldo 0 — não é omitida da página. */
  @Test
  void accountWithoutEntriesHasZeroBalanceInThePage() {
    var untouched = anAccount("Conta sem lançamentos", "BRL", AccountType.LIABILITY);

    var page = service.findPageWithBalances(0, 50);

    assertEquals(1, page.items().size());
    assertEquals(untouched.id(), page.items().getFirst().account().id());
    assertEquals(0, page.items().getFirst().balanceCents());
  }

  /** Página vazia não quebra a composição: sem conta, não há saldo a pedir. */
  @Test
  void emptyPageHasNoBalances() {
    var page = service.findPageWithBalances(0, 50);

    assertTrue(page.items().isEmpty());
    assertEquals(0, page.total());
  }

  /** O saldo da página concorda com a leitura unitária, inclusive negativo. */
  @Test
  void pageBalanceAgreesWithSingleAccountBalance() {
    var checking = anAccount("Conta Corrente", "BRL", AccountType.ASSET);
    var counterpart = anAccount("Contrapartida", "BRL", AccountType.ASSET);
    post(checking.id(), counterpart.id(), 2_000, Direction.CREDIT);

    var fromPage = service.findPageWithBalances(0, 50).items().stream()
            .filter(item -> item.account().id().equals(checking.id()))
            .findFirst().orElseThrow().balanceCents();

    assertEquals(-2_000, fromPage);
    assertEquals(service.findById(checking.id()).id(), checking.id());
  }

  /** Lança na conta {@code debit} do lado débito e equilibra na {@code credit}. */
  private void post(UUID debit, UUID credit, long cents) {
    post(debit, credit, cents, Direction.DEBIT);
  }

  private void post(UUID account, UUID counterpart, long cents, Direction direction) {
    var opposite = direction == Direction.DEBIT ? Direction.CREDIT : Direction.DEBIT;
    ledgerRepository.save(new Transaction(
            UUID.randomUUID(),
            java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS),
            "Ajuste",
            UUID.randomUUID().toString(),
            java.util.List.of(
                    new Entry(UUID.randomUUID(), account, direction, cents),
                    new Entry(UUID.randomUUID(), counterpart, opposite, cents))));
  }

  private Account anAccount(String name, String currency, AccountType type) {
    var account = new Account(UUID.randomUUID(), name, currency, type);
    accountRepository.save(account);
    return account;
  }
}
