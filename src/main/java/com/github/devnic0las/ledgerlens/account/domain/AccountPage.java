package com.github.devnic0las.ledgerlens.account.domain;

import java.util.List;

/**
 * Uma página de contas mais o total da tabela.
 *
 * <p><b>{@code total} existe aqui e não no extrato.</b> Contar contas é uma agregação barata
 * sobre uma tabela pequena; contar transações cresce com o histórico inteiro e anularia o ganho
 * de paginar. O mesmo motivo decide o algoritmo: {@code OFFSET} serve à tabela de contas porque
 * ela muda raramente; o extrato usa keyset porque muda o tempo todo.
 */
public record AccountPage(List<Account> accounts, long total) {

  public AccountPage {
    accounts = List.copyOf(accounts);
  }
}
