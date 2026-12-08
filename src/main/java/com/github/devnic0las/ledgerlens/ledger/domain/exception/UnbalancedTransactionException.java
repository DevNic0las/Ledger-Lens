package com.github.devnic0las.ledgerlens.ledger.domain.exception;

/**
 * A transação não fecha: a soma dos débitos é diferente da soma dos créditos.
 *
 * <p>Separada de {@link TooFewEntriesException} porque são violações diferentes: aqui os dois
 * lados existem e não se anulam. As duas são 422, mas com {@code code} distinto
 * ({@code TRANSACTION_UNBALANCED} e {@code TRANSACTION_TOO_FEW_ENTRIES}).
 */
public class UnbalancedTransactionException extends InvalidTransactionException {

  public UnbalancedTransactionException() {
    super("Transaction is unbalanced");
  }
}
