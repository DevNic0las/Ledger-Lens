package com.github.devnic0las.ledgerlens.ledger.application;

import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import com.github.devnic0las.ledgerlens.ledger.domain.TransactionPage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Caso de uso do extrato. Só orquestra: a ordenação e o keyset são do repositório, porque são
 * decisão de acesso a dados, não regra contábil.
 *
 * <p>{@code readOnly = true} porque listar não escreve — e é coerente com o
 * {@code POST /transactions/suggest-account}, que também é consulta declarada como tal.
 */
@Service
public class ListTransactionsService {

  private final LedgerRepository ledgerRepository;
  private final AccountRepository accountRepository;

  public ListTransactionsService(LedgerRepository ledgerRepository,
                                 AccountRepository accountRepository) {
    this.ledgerRepository = ledgerRepository;
    this.accountRepository = accountRepository;
  }

  @Transactional(readOnly = true)
  public TransactionPage list(ListingCursor cursor, int limit) {
    return ledgerRepository.list(cursor, limit);
  }

  /**
   * Extrato de uma conta.
   *
   * <p><b>Conta inexistente é {@code AccountNotFoundException}, que a borda traduz em 404.</b>
   * A porta de listagem sozinha não distingue "conta errada" de "conta sem extrato" — as duas
   * devolvem página vazia. A distinção é feita aqui, com a porta de contas, e é o que o
   * cliente precisa para corrigir o pedido em vez de achar que a conta está vazia.
   *
   * <p>A checagem de existência vem antes da listagem de propósito: falhar cedo evita uma
   * query de página que já se sabe inútil.
   */
  @Transactional(readOnly = true)
  public TransactionPage listByAccount(UUID accountId, ListingCursor cursor, int limit) {
    accountRepository.findById(accountId)
            .orElseThrow(() -> new AccountNotFoundException(accountId));
    return ledgerRepository.listByAccount(accountId, cursor, limit);
  }
}
