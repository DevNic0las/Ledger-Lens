package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * O seletor existe para cortar o prompt antes de uma chamada paga. Os testes fixam as três
 * propriedades que importam: o limite é respeitado, quem casou vem primeiro e o resultado é
 * determinístico (mesma entrada, mesma saída, independente da ordem recebida).
 */
class CandidateAccountSelectorTest {

  private static final int MAX = 30;

  private final CandidateAccountSelector selector = new CandidateAccountSelector(MAX);

  /** 50 contas, 2 casando: no máximo 30 e as 2 casadas no início. */
  @Test
  void matchingAccountsComeFirstAndTheLimitIsRespected() {
    List<Account> accounts = new ArrayList<>();
    accounts.add(account("Padaria Central", 1));
    accounts.add(account("Mercado Bom Preco", 2));
    for (int i = 3; i <= 50; i++) {
      accounts.add(account("Conta " + i, i));
    }

    var selected = selector.select("compra na padaria e no mercado", accounts);

    assertEquals(MAX, selected.size());
    List<UUID> ids = selected.stream().map(Account::id).toList();
    assertTrue(ids.contains(account("Padaria Central", 1).id()),
            "a conta que casou tem que estar entre as candidatas");
    assertTrue(ids.contains(account("Mercado Bom Preco", 2).id()),
            "a conta que casou tem que estar entre as candidatas");
    assertEquals("Mercado Bom Preco", selected.get(0).name(), "as casadas vêm primeiro");
    assertEquals("Padaria Central", selected.get(1).name(), "as casadas vêm primeiro");
  }

  /**
   * Nenhuma conta casa com a descrição, e ainda assim o limite é entregue: o provedor precisa
   * de candidatas para escolher, e cortar para zero transformaria "não sei" em "não existe conta".
   */
  @Test
  void withoutMatchesTheLimitIsFilledInDeterministicOrder() {
    List<Account> accounts = new ArrayList<>();
    for (int i = 1; i <= 50; i++) {
      accounts.add(account("Conta " + String.format("%02d", i), i));
    }

    var selected = selector.select("uber centro", accounts);

    assertEquals(MAX, selected.size());
    assertEquals("Conta 01", selected.get(0).name());
    assertEquals("Conta 30", selected.get(29).name());
  }

  /** Acento e caixa não podem impedir o casamento; foi bug real no fake. */
  @Test
  void matchesIgnoringAccentsAndCase() {
    var padaria = account("Padária São José", 1);
    var alimentacao = account("Alimentação", 2);

    assertTrue(names(selector.select("PADARIA", List.of(padaria, alimentacao)))
            .startsWith(padaria.name()));
    assertTrue(names(selector.select("ALIMENTACAO", List.of(alimentacao, padaria)))
            .startsWith(alimentacao.name()));
  }

  /** Menos contas que o limite: devolve todas, sem inventar nada. */
  @Test
  void fewerAccountsThanTheLimitReturnsAllOfThem() {
    List<Account> accounts = List.of(account("Padaria", 1), account("Mercado", 2));

    assertEquals(2, selector.select("qualquer coisa", accounts).size());
  }

  /**
   * "do" e "de" são frequentes em português e casariam com quase todo nome. O seletor completa
   * a lista até o limite, então a conta "de" continua aparecendo — o que se prova aqui é que ela
   * não é promovida: a prioridade é das contas que casaram por palavra de verdade.
   */
  @Test
  void shortWordsDoNotPromoteAccounts() {
    var de = account("de", 1);
    var doo = account("do", 2);
    var alimentacao = account("Alimentacao", 3);
    var transporte = account("Transporte", 4);

    var selected = selector.select("de do da alimentacao", List.of(de, doo, alimentacao, transporte));

    assertEquals("Alimentacao", selected.get(0).name(),
            "a conta que casou por palavra de verdade vem antes das que só casariam por 'de'/'do'");
    assertTrue(selected.indexOf(alimentacao) < selected.indexOf(de));
    assertTrue(selected.indexOf(alimentacao) < selected.indexOf(doo));
  }

  /** Mesma entrada em ordem diferente: mesmo resultado. Sem isso dois clientes divergem. */
  @Test
  void resultDoesNotDependOnInputOrder() {
    List<Account> accounts = new ArrayList<>();
    for (int i = 1; i <= 40; i++) {
      accounts.add(account("Conta " + String.format("%02d", i), i));
    }
    var reversed = new ArrayList<>(accounts);
    java.util.Collections.reverse(reversed);

    assertEquals(names(selector.select("nada casa", accounts)),
            names(selector.select("nada casa", reversed)));
  }

  /**
   * Empate de nome é resolvido pelo id comparado como texto. {@code UUID.compareTo} compara os
   * dois {@code long} com sinal e já nos queimou: um id começando em 9 ordena antes de um em 1.
   */
  @Test
  void nameTiesAreBrokenByTextualId() {
    UUID low = UUID.fromString("11111111-1111-1111-1111-111111111111");
    UUID high = UUID.fromString("99999999-9999-9999-9999-999999999999");
    var first = new Account(high, "Mesma Conta", "BRL", AccountType.ASSET);
    var second = new Account(low, "Mesma Conta", "BRL", AccountType.ASSET);

    var selected = selector.select("nada casa", List.of(first, second));

    assertEquals(low, selected.get(0).id());
  }

  /**
   * A fronteira do mínimo tem que ser inclusiva: uma palavra de exatamente
   * {@link CandidateAccountSelector#MIN_WORD_LENGTH} letras ainda é palavra útil. "pão", "luz",
   * "gás" e "IPTU" têm três letras e casariam se a comparação fosse {@code >} em vez de
   * {@code >=}. Matou o mutante {@code ConditionalsBoundaryMutator} da linha de
   * {@code rawWord.length() >= MIN_WORD_LENGTH}.
   */
  @Test
  void aWordWithExactlyTheMinimumLengthStillMatches() {
    var gas = account("Conta de Gas", 1);
    var outro = account("Conta de Agua", 2);

    var selected = selector.select("paguei o gas", List.of(gas, outro));

    assertEquals("Conta de Gas", selected.get(0).name(),
            "palavra de 3 letras tem que casar, senão a fronteira do mínimo está errada");
  }

  @Test
  void emptyInputReturnsEmptyList() {
    assertTrue(selector.select("qualquer coisa", List.of()).isEmpty());
  }

  @Test
  void blankDescriptionReturnsTheFirstOfTheLimit() {
    List<Account> accounts = List.of(account("B Conta", 2), account("A Conta", 1));

    var selected = selector.select("   ", accounts);

    assertEquals("A Conta", selected.get(0).name(), "ordem determinística mesmo sem descrição");
  }

  private static String names(List<Account> accounts) {
    return accounts.stream().map(Account::name).collect(java.util.stream.Collectors.joining("|"));
  }

  /**
   * Id sintético com a parte alta zerada mas determinística. O {@code mostSigBits} vem do
   * semente para que ids diferentes tenham ordem textual igual à numérica nos casos em que isso
   * importa; o teste de desempate usa ids explícitos justamente para expor a diferença.
   */
  private static Account account(String name, int seed) {
    return new Account(
            new UUID(seed, 0L), name, "BRL", AccountType.EXPENSE);
  }
}
