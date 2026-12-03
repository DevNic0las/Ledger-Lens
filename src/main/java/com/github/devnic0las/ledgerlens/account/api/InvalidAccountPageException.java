package com.github.devnic0las.ledgerlens.account.api;

/**
 * {@code page} ou {@code size} fora da faixa aceita.
 *
 * <p>Vive na camada {@code api} porque a faixa é decisão de contrato HTTP, não regra contábil.
 */
public class InvalidAccountPageException extends RuntimeException {

  public InvalidAccountPageException(String message) {
    super(message);
  }
}
