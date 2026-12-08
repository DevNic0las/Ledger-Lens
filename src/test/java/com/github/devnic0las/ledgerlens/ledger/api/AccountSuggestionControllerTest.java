package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.application.AccountSuggestionService;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import com.github.devnic0las.ledgerlens.ledger.application.ListTransactionsService;
import com.github.devnic0las.ledgerlens.ledger.application.PostTransactionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP de {@code POST /transactions/suggest-account}. O serviço é mockado: o limiar e
 * a validação de existência já têm testes próprios; o que se mede aqui é status e corpo.
 */
@WebMvcTest(TransactionController.class)
class AccountSuggestionControllerTest {

  private static final UUID MARKET_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  private static final String BODY = "{\"description\":\"Compra no mercado\"}";

  @Autowired
  MockMvc mvc;

  @MockitoBean
  PostTransactionService postTransactionService;

  @MockitoBean
  AccountSuggestionService suggestionService;

  @MockitoBean
  ListTransactionsService listTransactionsService;

  @Test
  void returns200WithTheSuggestedAccount() throws Exception {
    when(suggestionService.suggest(any())).thenReturn(new Suggestion(MARKET_ID, 1.0));

    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountId").value(MARKET_ID.toString()))
            .andExpect(jsonPath("$.confidence").value(1.0));
  }

  /** Confiança baixa: 200 com id nulo e o valor calculado preservado. Não é erro do pedido. */
  @Test
  void lowConfidenceReturns200WithNullAccountIdAndTheComputedValue() throws Exception {
    when(suggestionService.suggest(any())).thenReturn(new Suggestion(null, 0.4));

    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountId").doesNotExist())
            .andExpect(jsonPath("$.confidence").value(0.4));
  }

  @Test
  void emptySuggestionIs200NotError() throws Exception {
    when(suggestionService.suggest(any())).thenReturn(Suggestion.empty());

    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.confidence").value(0.0));
  }

  /** Falha do provedor tem status próprio: 502, não 500 e não 200 vazio. */
  @Test
  void providerFailureBecomes502() throws Exception {
    when(suggestionService.suggest(any()))
            .thenThrow(new SuggestionProviderException("provider failed", new IllegalStateException("offline")));

    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY))
            .andExpect(status().isBadGateway())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(502))
            .andExpect(jsonPath("$.title").value("Suggestion provider failed"))
            .andExpect(jsonPath("$.code").value("SUGGESTION_PROVIDER_UNAVAILABLE"))
            .andExpect(jsonPath("$.message")
                    .value("The account suggestion provider is currently unavailable"));
  }

  /** O 502 não pode vazar a causa interna: mensagem de exceção, classe ou stack trace. */
  @Test
  void providerFailureDoesNotLeakInternals() throws Exception {
    when(suggestionService.suggest(any()))
            .thenThrow(new SuggestionProviderException("provider failed", new IllegalStateException("offline")));

    var body = mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY))
            .andExpect(status().isBadGateway())
            .andReturn().getResponse().getContentAsString();

    assertFalse(body.contains("offline"), body);
    assertFalse(body.contains("IllegalStateException"), body);
    assertFalse(body.contains("java."), body);
  }

  @Test
  void blankDescriptionBecomes400() throws Exception {
    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"description\":\"   \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"));

    verifyNoInteractions(suggestionService);
  }

  @Test
  void missingDescriptionBecomes400() throws Exception {
    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"));

    verifyNoInteractions(suggestionService);
  }

  /** Duas centenas cabem; a partir de 201 caracteres o pedido não é aceito. */
  @Test
  void descriptionOfExactly200CharactersIsAccepted() throws Exception {
    when(suggestionService.suggest(any())).thenReturn(Suggestion.empty());

    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"description\":\"" + "a".repeat(200) + "\"}"))
            .andExpect(status().isOk());
  }

  @Test
  void descriptionLongerThan200CharactersBecomes400() throws Exception {
    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"description\":\"" + "a".repeat(201) + "\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"));

    verifyNoInteractions(suggestionService);
  }

  @Test
  void malformedJsonBecomes400() throws Exception {
    mvc.perform(post("/transactions/suggest-account")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{ \"description\": "))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST_BODY"));

    verifyNoInteractions(suggestionService);
  }
}
