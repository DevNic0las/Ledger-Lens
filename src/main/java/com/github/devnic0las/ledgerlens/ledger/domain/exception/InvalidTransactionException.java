package com.github.devnic0las.ledgerlens.ledger.domain.exception;

/**
 * Violação de regra contábil na construção de uma transação.
 *
 * <p>É a <b>base</b> das duas violações que a borda HTTP distingue: menos de dois lançamentos
 * ({@link TooFewEntriesException}) e débitos diferentes de créditos
 * ({@link UnbalancedTransactionException}). Existe abstrata de propósito: uma transação
 * inválida é sempre uma das duas, e permitir instanciar a base deixaria um "erro de transação
 * genérico" sem {@code code} definido no contrato.
 *
 * <p>Existe para que a borda HTTP saiba distinguir uma regra de negócio violada de um
 * {@link IllegalArgumentException} qualquer. Mapear todo {@code IllegalArgumentException} para
 * 422 esconderia bug de programação como erro do cliente.
 *
 * <p>Estende {@link IllegalArgumentException} para preservar o contrato que os testes e o
 * {@code Ledger} em memória já esperam.
 */
public abstract class InvalidTransactionException extends IllegalArgumentException {

  protected InvalidTransactionException(String message) {
    super(message);
  }
}
