package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.application.AccountSuggestionService;
import com.github.devnic0las.ledgerlens.ledger.application.ListTransactionsService;
import com.github.devnic0las.ledgerlens.ledger.application.PostTransactionService;
import com.github.devnic0las.ledgerlens.ledger.domain.Direction;
import com.github.devnic0las.ledgerlens.ledger.domain.Entry;
import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;
import com.github.devnic0las.ledgerlens.ledger.domain.Transaction;
import com.github.devnic0las.ledgerlens.ledger.domain.TransactionPage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP de {@code GET /transactions}. O serviço é mockado: ordenação, keyset e custo de
 * query têm testes próprios contra Postgres real; aqui se mede status, corpo e validação da
 * borda.
 */
@WebMvcTest(TransactionController.class)
class TransactionListingControllerTest {

  private static final Instant OCCURRED_AT = Instant.parse("2026-07-01T10:00:00Z");
  private static final UUID TX_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

  @Autowired
  MockMvc mvc;

  @MockitoBean
  PostTransactionService postTransactionService;

  @MockitoBean
  AccountSuggestionService suggestionService;

  @MockitoBean
  ListTransactionsService listService;

  @Test
  void listsTransactionsWithTheDefaultPageSize() throws Exception {
    when(listService.list(any(), anyInt())).thenReturn(pageWith(oneTransaction()));

    mvc.perform(get("/transactions"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].id").value(TX_ID.toString()))
            .andExpect(jsonPath("$.items[0].description").value("Pix"))
            .andExpect(jsonPath("$.items[0].entries.length()").value(2));

    verify(listService).list(any(), eq(TransactionController.DEFAULT_PAGE_SIZE));
  }

  /** Sem próxima página, o campo é omitido: ausência de chave diz "acabou". */
  @Test
  void omitsNextCursorOnTheLastPage() throws Exception {
    when(listService.list(any(), anyInt())).thenReturn(pageWith(oneTransaction()));

    mvc.perform(get("/transactions"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.nextCursor").doesNotExist());
  }

  /** Com próxima página, o cursor volta como token opaco — não como data e id soltos. */
  @Test
  void returnsAnOpaqueNextCursorWhenThereIsMore() throws Exception {
    var cursor = new ListingCursor(OCCURRED_AT, TX_ID);
    when(listService.list(any(), anyInt()))
            .thenReturn(new TransactionPage(List.of(oneTransaction()), cursor));

    // O token em si: os itens da página expõem occurredAt e id de propósito, o cursor não.
    var token = com.jayway.jsonpath.JsonPath.<String>read(
            mvc.perform(get("/transactions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nextCursor").exists())
                    .andReturn().getResponse().getContentAsString(),
            "$.nextCursor");

    // Não é criptografia — base64 decodifica. O que se garante é que o cliente não *monta*
    // um cursor a partir de campos soltos, então mudar a ordenação não quebra consumidor.
    org.junit.jupiter.api.Assertions.assertFalse(token.contains("|"),
            "o separador interno não deve aparecer cru: " + token);
    org.junit.jupiter.api.Assertions.assertNotEquals(OCCURRED_AT.toString(), token);
  }

  /** O cursor devolvido é aceito de volta: o cliente consegue pedir a página seguinte. */
  @Test
  void acceptsTheCursorItIssued() throws Exception {
    var cursor = new ListingCursor(OCCURRED_AT, TX_ID);
    var token = CursorCodec.encode(cursor);
    when(listService.list(eq(cursor), anyInt())).thenReturn(pageWith(oneTransaction()));

    mvc.perform(get("/transactions").param("cursor", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1));
  }

  @Test
  void cursorWithoutParameterStartsFromTheBeginning() throws Exception {
    when(listService.list(eq(ListingCursor.first()), anyInt())).thenReturn(pageWith());

    mvc.perform(get("/transactions"))
            .andExpect(status().isOk());
  }

  /** Lista vazia é 200 com items vazio, não 404: a coleção existe. */
  @Test
  void emptyLedgerIsEmptyItemsNot404() throws Exception {
    when(listService.list(any(), anyInt())).thenReturn(pageWith());

    mvc.perform(get("/transactions"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isArray())
            .andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void respectsAnExplicitLimit() throws Exception {
    when(listService.list(any(), eq(5))).thenReturn(pageWith());

    mvc.perform(get("/transactions").param("limit", "5"))
            .andExpect(status().isOk());

    verify(listService).list(any(), eq(5));
  }

  /** Acima do teto é 400: cortar em silêncio esconderia que o pedido não foi atendido. */
  @Test
  void rejectsLimitAboveTheCeiling() throws Exception {
    mvc.perform(get("/transactions").param("limit", "101"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.title").value("Invalid page size"))
            .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
  }

  @Test
  void rejectsZeroLimit() throws Exception {
    mvc.perform(get("/transactions").param("limit", "0"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title").value("Invalid page size"))
            .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
  }

  @Test
  void rejectsNegativeLimit() throws Exception {
    mvc.perform(get("/transactions").param("limit", "-3"))
            .andExpect(status().isBadRequest());
  }

  /** Token torto é erro do cliente: 400, e não 500. */
  @Test
  void rejectsACursorThatIsNotAToken() throws Exception {
    mvc.perform(get("/transactions").param("cursor", "isto-nao-e-um-cursor"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.title").value("Invalid cursor"))
            .andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
  }

  @Test
  void rejectsACursorWithTheRightShapeButAWrongInstant() throws Exception {
    var raw = "nao-e-uma-data|" + TX_ID;
    var token = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));

    mvc.perform(get("/transactions").param("cursor", token))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title").value("Invalid cursor"))
            .andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
  }

  // ---------- filtro por conta ----------

  @Test
  void passesTheAccountIdToTheFilteredUseCase() throws Exception {
    var accountId = UUID.randomUUID();
    when(listService.listByAccount(eq(accountId), any(), anyInt()))
            .thenReturn(pageWith(oneTransaction()));

    mvc.perform(get("/transactions").param("accountId", accountId.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1));
  }

  /** Sem accountId, o caminho global é usado — o filtro não vaza para a listagem geral. */
  @Test
  void withoutAccountIdUsesTheGlobalUseCase() throws Exception {
    when(listService.list(any(), anyInt())).thenReturn(pageWith());

    mvc.perform(get("/transactions"))
            .andExpect(status().isOk());

    verify(listService, org.mockito.Mockito.never())
            .listByAccount(any(), any(), anyInt());
  }

  /** Conta inexistente é 404, não lista vazia: a ação do cliente é diferente. */
  @Test
  void unknownAccountIs404() throws Exception {
    var accountId = UUID.randomUUID();
    when(listService.listByAccount(eq(accountId), any(), anyInt()))
            .thenThrow(new com.github.devnic0las.ledgerlens.account.domain.exception
                    .AccountNotFoundException(accountId));

    mvc.perform(get("/transactions").param("accountId", accountId.toString()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }

  /** accountId que não é UUID é 400: o Spring falha na conversão antes do controller. */
  @Test
  void malformedAccountIdIs400() throws Exception {
    mvc.perform(get("/transactions").param("accountId", "nao-e-uuid"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }

  /** O filtro combina com paginação: cursor e accountId juntos. */
  @Test
  void combinesAccountFilterWithCursor() throws Exception {
    var accountId = UUID.randomUUID();
    var cursor = new ListingCursor(OCCURRED_AT, TX_ID);
    var token = CursorCodec.encode(cursor);
    when(listService.listByAccount(eq(accountId), eq(cursor), anyInt()))
            .thenReturn(pageWith(oneTransaction()));

    mvc.perform(get("/transactions")
                    .param("accountId", accountId.toString())
                    .param("cursor", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1));
  }

  private static TransactionPage pageWith(Transaction... transactions) {
    return new TransactionPage(List.of(transactions), null);
  }

  private static Transaction oneTransaction() {
    return new Transaction(
            TX_ID,
            OCCURRED_AT,
            "Pix",
            "chave-1",
            List.of(
                    new Entry(UUID.randomUUID(), UUID.randomUUID(), Direction.DEBIT, 1000),
                    new Entry(UUID.randomUUID(), UUID.randomUUID(), Direction.CREDIT, 1000)));
  }
}
