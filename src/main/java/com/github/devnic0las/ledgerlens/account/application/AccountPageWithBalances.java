package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.AccountPage;

import java.util.List;

/**
 * Página de contas com o saldo derivado de cada uma.
 *
 * <p><b>{@code total} continua sendo o da tabela</b>, não o tamanho de {@code items}: é o que
 * permite ao cliente calcular quantas páginas existem. {@code OFFSET} segue sendo o algoritmo
 * porque a tabela de contas muda raramente — o extrato, que muda o tempo todo, usa keyset.
 *
 * <p>O saldo é composto na camada de aplicação a partir de {@link AccountPage} e de uma leitura
 * agregada em lote do ledger; nem o controller calcula saldo, nem o domínio guarda saldo.
 */
public record AccountPageWithBalances(List<AccountWithBalance> items, long total) {

  public AccountPageWithBalances {
    items = List.copyOf(items);
  }
}
