package com.github.devnic0las.ledgerlens.account.domain;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Invariantes de {@link Suggestion}. {@code confidence} é probabilidade, não dinheiro: por isso
 * é {@code double} limitado a {@code [0,1]}, enquanto todo valor monetário do projeto continua
 * sendo {@code long} de centavos.
 */
class SuggestionTest {

  @Test
  void emptySuggestionHasNoAccountAndZeroConfidence() {
    var suggestion = Suggestion.empty();

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  @Test
  void acceptsConfidenceAtBothBounds() {
    var id = UUID.randomUUID();

    assertEquals(0.0, new Suggestion(id, 0.0).confidence());
    assertEquals(1.0, new Suggestion(id, 1.0).confidence());
  }

  @Test
  void rejectsConfidenceAboveOne() {
    assertThrows(IllegalArgumentException.class,
            () -> new Suggestion(UUID.randomUUID(), 1.000_001));
  }

  @Test
  void rejectsNegativeConfidence() {
    assertThrows(IllegalArgumentException.class,
            () -> new Suggestion(UUID.randomUUID(), -0.000_001));
  }

  /** {@code NaN} passa por qualquer comparação ingênua; precisa ser recusado explicitamente. */
  @Test
  void rejectsNaNConfidence() {
    assertThrows(IllegalArgumentException.class,
            () -> new Suggestion(UUID.randomUUID(), Double.NaN));
  }
}
