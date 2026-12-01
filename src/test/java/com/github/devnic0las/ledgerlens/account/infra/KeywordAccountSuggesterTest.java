package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * O sugeridor falso precisa ser determinístico: mesma entrada, mesma saída, sempre. Sem isso
 * nem o teste nem o demo público têm resultado reproduzível.
 */
class KeywordAccountSuggesterTest {

  private final KeywordAccountSuggester suggester = new KeywordAccountSuggester();

  @Test
  void matchesWholeAccountNameWithCertainty() {
    var mercado = account("Mercado", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");
    var padaria = account("Padaria", AccountType.EXPENSE, "22222222-2222-2222-2222-222222222222");

    var suggestion = suggester.suggest("Compra no mercado", List.of(padaria, mercado));

    assertEquals(mercado.id(), suggestion.accountId());
    assertEquals(1.0, suggestion.confidence());
  }

  /** Casamento parcial: metade do nome da conta é o que dá a confiança de 0.5. */
  @Test
  void countsOnlyTheShareOfTheAccountNamePresentInTheDescription() {
    var corrente = account("Conta Corrente", AccountType.ASSET, "11111111-1111-1111-1111-111111111111");

    var suggestion = suggester.suggest("Pagamento da conta", List.of(corrente));

    assertEquals(corrente.id(), suggestion.accountId());
    assertEquals(0.5, suggestion.confidence());
  }

  @Test
  void ignoresCaseAndAccents() {
    var padaria = account("Padária São José", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");

    var suggestion = suggester.suggest("PADARIA sao jose", List.of(padaria));

    assertEquals(padaria.id(), suggestion.accountId());
    assertEquals(1.0, suggestion.confidence());
  }

  @Test
  void returnsEmptyWhenNothingMatches() {
    var padaria = account("Padaria", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");

    var suggestion = suggester.suggest("Combustível do carro", List.of(padaria));

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  @Test
  void returnsEmptyWhenThereAreNoAccounts() {
    var suggestion = suggester.suggest("Compra no mercado", List.of());

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  @Test
  void returnsEmptyForBlankDescription() {
    var mercado = account("Mercado", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");

    assertNull(suggester.suggest("   ", List.of(mercado)).accountId());
  }

  /**
   * Empate de pontuação: quem decide é a ordem do nome e, se o nome também empatar, o id. A
   * ordem da lista de entrada não pode influenciar o resultado.
   */
  @Test
  void breaksTiesByNameRegardlessOfInputOrder() {
    var mercado = account("Mercado", AccountType.EXPENSE, "22222222-2222-2222-2222-222222222222");
    var padaria = account("Padaria", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");
    var description = "mercado padaria";

    var first = suggester.suggest(description, List.of(mercado, padaria));
    var second = suggester.suggest(description, List.of(padaria, mercado));

    assertEquals(mercado.id(), first.accountId(), "Mercado vem antes de Padaria por nome");
    assertEquals(mercado.id(), second.accountId(), "a ordem da entrada não decide o empate");
  }

  /** Mesmo nome (moedas diferentes): o desempate final é o id, comparado como UUID. */
  @Test
  void breaksNameTiesByAccountId() {
    var smaller = account("Mercado", AccountType.EXPENSE, "11111111-1111-1111-1111-111111111111");
    var larger = account("Mercado", AccountType.EXPENSE, "99999999-9999-9999-9999-999999999999");

    var first = suggester.suggest("mercado", List.of(larger, smaller));
    var second = suggester.suggest("mercado", List.of(smaller, larger));

    assertEquals(smaller.id(), first.accountId());
    assertEquals(smaller.id(), second.accountId());
  }

  private static Account account(String name, AccountType type, String id) {
    return new Account(UUID.fromString(id), name, "BRL", type);
  }
}
