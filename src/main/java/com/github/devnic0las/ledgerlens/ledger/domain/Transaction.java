package com.github.devnic0las.ledgerlens.ledger.domain;

import com.github.devnic0las.ledgerlens.ledger.domain.exception.TooFewEntriesException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.UnbalancedTransactionException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Transação contábil: cabeçalho mais os lançamentos que se anulam.
 *
 * <p>As duas invariantes contábeis moram no construtor, cada uma com a exceção específica:
 * menos de dois lançamentos lança {@link TooFewEntriesException} e débitos diferentes de
 * créditos lança {@link UnbalancedTransactionException}. A borda HTTP traduz cada uma para um
 * {@code code} diferente ({@code TRANSACTION_TOO_FEW_ENTRIES} / {@code TRANSACTION_UNBALANCED}),
 * e é por isso que a violação não é uma exceção só: o cliente precisa saber o que corrigir.
 *
 * <p><b>A regra contábil não mudou.</b> Continua sendo mínimo de dois lançamentos e
 * {@code soma(débitos) == soma(créditos)}; o que mudou foi o diagnóstico.
 */
public record Transaction(UUID id, Instant occurredAt, String description,
                          String idempotencyKey, List<Entry> entries) {


  public Transaction {
    if (id == null) {
      throw new NullPointerException("Transaction id is required");
    }
    if (entries == null) {
      throw new NullPointerException("Transaction entries are required");
    }
    if (entries.size() < 2) {
      throw new TooFewEntriesException();
    }
    entries = List.copyOf(entries);

    long debits = 0;
    long credits = 0;

    for (Entry entry : entries) {
      if (entry.direction() == Direction.DEBIT) {
        debits += entry.amountCents();
      } else {
        credits += entry.amountCents();
      }
    }

    if (debits != credits) {
      throw new UnbalancedTransactionException();
    }
  }
}
