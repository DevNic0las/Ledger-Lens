package com.github.devnic0las.ledgerlens.ledger.application;

import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import com.github.devnic0las.ledgerlens.ledger.domain.TransactionPage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

  public ListTransactionsService(LedgerRepository ledgerRepository) {
    this.ledgerRepository = ledgerRepository;
  }

  @Transactional(readOnly = true)
  public TransactionPage list(ListingCursor cursor, int limit) {
    return ledgerRepository.list(cursor, limit);
  }
}
