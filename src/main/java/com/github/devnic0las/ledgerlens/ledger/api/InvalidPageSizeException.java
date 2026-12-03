package com.github.devnic0las.ledgerlens.ledger.api;

/**
 * {@code limit} pedido fora de {@code [1, MAX_PAGE_SIZE]}.
 *
 * <p>Vive na camada {@code api} porque a faixa é decisão de contrato HTTP, não regra contábil:
 * o domínio não tem por que saber qual é o teto de uma página.
 */
class InvalidPageSizeException extends RuntimeException {

  InvalidPageSizeException(int requested) {
    super("limit must be between 1 and " + TransactionController.MAX_PAGE_SIZE
            + ", got " + requested);
  }
}
