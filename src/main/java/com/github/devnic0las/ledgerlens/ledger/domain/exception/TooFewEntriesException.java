package com.github.devnic0las.ledgerlens.ledger.domain.exception;

/**
 * A transação tem menos de dois lançamentos.
 *
 * <p>Separada de {@link UnbalancedTransactionException} porque são violações diferentes: aqui
 * falta lançamento (o pedido nem chegou a ter dois lados), lá os dois lados existem e não
 * fecham. As duas são 422, mas com {@code code} distinto
 * ({@code TRANSACTION_TOO_FEW_ENTRIES} e {@code TRANSACTION_UNBALANCED}) para o cliente saber
 * o que corrigir sem interpretar texto.
 */
public class TooFewEntriesException extends InvalidTransactionException {

  public TooFewEntriesException() {
    super("Transaction must have at least two entries");
  }
}
