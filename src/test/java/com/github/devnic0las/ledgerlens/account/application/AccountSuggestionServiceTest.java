package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * O serviço é o único ponto que garante que a sugestão devolvida aponta para uma conta que
 * existe, e que o limiar de confiança é decisão da aplicação — não do provedor.
 */
@ExtendWith(MockitoExtension.class)
class AccountSuggestionServiceTest {

  private static final UUID MARKET_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  @Mock
  CandidateAccountReader candidateAccountReader;

  @Mock
  CandidateAccountSelector selector;

  /** Só o teste de escrita usa o repositório: ele prova a garantia um nível abaixo do serviço. */
  @Mock
  AccountRepository accountRepository;

  @Mock
  AccountSuggester suggester;

  @InjectMocks
  AccountSuggestionService service;

  @Test
  void returnsTheSuggestionWhenTheAccountExists() {
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenReturn(new Suggestion(MARKET_ID, 1.0));

    var suggestion = service.suggest("Compra no mercado");

    assertEquals(MARKET_ID, suggestion.accountId());
    assertEquals(1.0, suggestion.confidence());
  }

  /** Id inventado pelo provedor não pode escapar: vira sugestão vazia, com confiança zerada. */
  @Test
  void hallucinatedAccountIdBecomesEmptySuggestionWithZeroConfidence() {
    var invented = UUID.randomUUID();
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenReturn(new Suggestion(invented, 0.9));

    var suggestion = service.suggest("Compra no mercado");

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence(), "id inexistente zera a confiança, não a repassa");
  }

  /**
   * O id é validado contra as candidatas <b>enviadas ao provedor</b>, não contra a tabela
   * inteira. Uma conta que existe mas ficou fora do corte não volta como sugestão: o provedor
   * nunca a viu, então um id dela só pode ter sido inventado.
   */
  @Test
  void idOutsideTheSentCandidatesIsDiscardedEvenIfItExists() {
    var outsideTheCut = UUID.fromString("33333333-3333-3333-3333-333333333333");
    var outside = new Account(outsideTheCut, "Fora do corte", "BRL", AccountType.EXPENSE);
    when(candidateAccountReader.read()).thenReturn(List.of(market(), outside));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList()))
            .thenReturn(new Suggestion(outsideTheCut, 0.9));

    var suggestion = service.suggest("Compra no mercado");

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  /** Confiança baixa mantém o valor calculado: o cliente vê o quão perto a sugestão chegou. */
  @Test
  void lowConfidenceKeepsTheValueAndDropsTheAccountId() {
    // Valor literal, não MIN_CONFIDENCE - algo: a aritmética de double daria um resultado que
    // não é comparável por igualdade exata e o teste passaria a medir outra coisa.
    double belowThreshold = 0.4;
    assertTrue(belowThreshold < AccountSuggestionService.MIN_CONFIDENCE);
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenReturn(new Suggestion(MARKET_ID, belowThreshold));

    var suggestion = service.suggest("Compra no mercadinho");

    assertNotNull(suggestion, "confiança baixa devolve sugestão sem id, nunca null");
    assertNull(suggestion.accountId());
    assertEquals(belowThreshold, suggestion.confidence());
  }

  @Test
  void confidenceExactlyAtTheThresholdIsSuggested() {
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList()))
            .thenReturn(new Suggestion(MARKET_ID, AccountSuggestionService.MIN_CONFIDENCE));

    assertEquals(MARKET_ID, service.suggest("Compra no mercado").accountId());
  }

  /** Sem conta cadastrada não há o que sugerir: o provedor nem é chamado. */
  @Test
  void emptyAccountListSkipsTheProviderEntirely() {
    when(candidateAccountReader.read()).thenReturn(List.of());

    var suggestion = service.suggest("Compra no mercado");

    assertNotNull(suggestion, "sem contas devolve sugestão vazia, nunca null");
    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
    verifyNoInteractions(suggester);
  }

  /**
   * Quando o provedor responde "não sei" (id nulo), o serviço repassa a sugestão como veio em
   * vez de reconstruí-la. Reconstruir zeraria a confiança que o provedor informou, e é justamente
   * ela que diz ao cliente o quão perto ele chegou. O repasse precisa ser o objeto, nunca null.
   */
  @Test
  void providerSayingNoAnswerIsPassedThroughUnchanged() {
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenReturn(new Suggestion(null, 0.3));

    var suggestion = service.suggest("Compra sem graça");

    assertNotNull(suggestion, "provedor sem resposta devolve a sugestão, nunca null");
    assertNull(suggestion.accountId());
    assertEquals(0.3, suggestion.confidence(), "a confiança informada não pode ser zerada no repasse");
  }

  /**
   * O contrato de {@code suggest} é "nunca null": os três caminhos de saída antecipada
   * (lista vazia, sem candidatas depois do corte, confiança baixa) devolvem uma
   * {@link Suggestion}, vazia quando for o caso. Um retorno nulo estouraria no controller como
   * 500 em vez de 200 vazio, que é a resposta prevista.
   */
  @Test
  void noEarlyExitReturnsNull() {
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of());

    assertNotNull(service.suggest("Compra no mercado"), "corte vazio devolve sugestão vazia");
  }

  /**
   * A falha do provedor é distinguível de bug nosso: vira {@link SuggestionProviderException},
   * que a borda traduz em 502. A causa original é preservada.
   */
  @Test
  void providerFailureBecomesSuggestionProviderException() {
    var cause = new IllegalStateException("provider offline");
    when(candidateAccountReader.read()).thenReturn(List.of(market()));
    when(selector.select(anyString(), anyList())).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenThrow(cause);

    var thrown = assertThrows(SuggestionProviderException.class, () -> service.suggest("Compra"));

    assertEquals(cause, thrown.getCause());
  }

  /** Sugerir é leitura: nenhum caminho pode gravar conta. */
  @Test
  void neverWritesAnything() {
    when(accountRepository.findAll()).thenReturn(List.of(market()));
    when(suggester.suggest(anyString(), anyList())).thenReturn(Suggestion.empty());
    // Serviço real sobre o leitor real: a única porta de persistência do caminho de sugestão
    // é o CandidateAccountReader, que só expõe leitura. A verificação de save no repositório
    // prova que nada abaixo dele escreve, nem por acidente.
    var underTest = new AccountSuggestionService(
            new CandidateAccountReader(accountRepository),
            new CandidateAccountSelector(30),
            suggester);

    underTest.suggest("Compra no mercado");

    verify(accountRepository, never()).save(any(Account.class));
    verify(accountRepository, never()).findAllByIds(any());
  }

  private static Account market() {
    return new Account(MARKET_ID, "Mercado", "BRL", AccountType.EXPENSE);
  }
}
