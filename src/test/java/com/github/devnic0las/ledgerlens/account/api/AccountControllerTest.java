package com.github.devnic0las.ledgerlens.account.api;

import com.github.devnic0las.ledgerlens.account.application.AccountBalanceService;
import com.github.devnic0las.ledgerlens.account.application.AccountPageWithBalances;
import com.github.devnic0las.ledgerlens.account.application.AccountQueryService;
import com.github.devnic0las.ledgerlens.account.application.AccountWithBalance;
import com.github.devnic0las.ledgerlens.account.application.CreateAccountService;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountAlreadyExistsException;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AccountController.class)
class AccountControllerTest {

  private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  @Autowired
  MockMvc mvc;

  @MockitoBean
  AccountBalanceService service;

  @MockitoBean
  AccountQueryService queryService;

  @MockitoBean
  CreateAccountService createService;

  // ---------- POST /accounts ----------

  /** O cliente não manda id: o servidor gera e o Location aponta para /accounts/{id}. */
  @Test
  void createsAccountAndReturns201WithTheGeneratedId() throws Exception {
    when(createService.create(any())).thenReturn(
            new Account(ACCOUNT_ID, "Conta Corrente", "BRL", AccountType.ASSET));

    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"name":"Conta Corrente","currency":"BRL","type":"ASSET"}
                            """))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/accounts/" + ACCOUNT_ID))
            .andExpect(jsonPath("$.id").value(ACCOUNT_ID.toString()))
            .andExpect(jsonPath("$.name").value("Conta Corrente"))
            .andExpect(jsonPath("$.currency").value("BRL"))
            .andExpect(jsonPath("$.type").value("ASSET"));
  }

  @Test
  void duplicateNameAndCurrencyBecomes409() throws Exception {
    when(createService.create(any()))
            .thenThrow(new AccountAlreadyExistsException("Account already exists: Caixa, BRL"));

    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"name":"Caixa","currency":"BRL","type":"ASSET"}
                            """))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(409))
            .andExpect(jsonPath("$.title").value("Account already exists"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_ALREADY_EXISTS"));
  }

  @Test
  void missingFieldBecomes400() throws Exception {
    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"currency":"BRL","type":"ASSET"}
                            """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

    org.mockito.Mockito.verifyNoInteractions(createService);
  }

  @Test
  void unknownCurrencyBecomes400() throws Exception {
    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"name":"Caixa","currency":"BITCOIN","type":"ASSET"}
                            """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

    org.mockito.Mockito.verifyNoInteractions(createService);
  }

  @Test
  void unknownAccountTypeBecomes400() throws Exception {
    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"name":"Caixa","currency":"BRL","type":"BITCOIN"}
                            """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
  }

  // ---------- GET /accounts ----------

  @Test
  void listsAccountsInAnEnvelopeWithTheTotalAndEachBalance() throws Exception {
    when(queryService.findPageWithBalances(0, AccountController.DEFAULT_PAGE_SIZE))
            .thenReturn(new AccountPageWithBalances(
                    List.of(
                            new AccountWithBalance(
                                    new Account(ACCOUNT_ID, "Conta Corrente", "BRL", AccountType.ASSET),
                                    10_000),
                            new AccountWithBalance(
                                    new Account(UUID.fromString("22222222-2222-2222-2222-222222222222"),
                                            "Conta Receita", "USD", AccountType.REVENUE),
                                    -2_500)),
                    2));

    mvc.perform(get("/accounts"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].id").value(ACCOUNT_ID.toString()))
            .andExpect(jsonPath("$.items[0].name").value("Conta Corrente"))
            .andExpect(jsonPath("$.items[0].balanceCents").value(10_000))
            .andExpect(jsonPath("$.items[1].currency").value("USD"))
            // Saldo pode ser negativo: o ledger não esconde saldo invertido.
            .andExpect(jsonPath("$.items[1].balanceCents").value(-2_500))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(AccountController.DEFAULT_PAGE_SIZE))
            .andExpect(jsonPath("$.total").value(2));
  }

  /**
   * {@code balanceCents} existe só na listagem. {@code POST /accounts} e
   * {@code GET /accounts/{id}} mantêm o contrato antigo, sem saldo.
   */
  @Test
  void balanceIsOnlyInTheListingNotInTheAccountOrCreationResponse() throws Exception {
    when(createService.create(any())).thenReturn(
            new Account(ACCOUNT_ID, "Conta Corrente", "BRL", AccountType.ASSET));
    when(queryService.findById(ACCOUNT_ID))
            .thenReturn(new Account(ACCOUNT_ID, "Conta Corrente", "BRL", AccountType.ASSET));

    mvc.perform(post("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"name":"Conta Corrente","currency":"BRL","type":"ASSET"}
                            """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.balanceCents").doesNotExist());

    mvc.perform(get("/accounts/{id}", ACCOUNT_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.balanceCents").doesNotExist());
  }

  /** Lista vazia é 200 com `items: []`, não 404: o recurso é a coleção, e ela existe vazia. */
  @Test
  void emptyListIs200WithEmptyItems() throws Exception {
    when(queryService.findPageWithBalances(0, AccountController.DEFAULT_PAGE_SIZE))
            .thenReturn(new AccountPageWithBalances(List.of(), 0));

    mvc.perform(get("/accounts"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isArray())
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.total").value(0));
  }

  @Test
  void translatesPageAndSizeIntoAnOffset() throws Exception {
    when(queryService.findPageWithBalances(20, 10))
            .thenReturn(new AccountPageWithBalances(List.of(), 0));

    mvc.perform(get("/accounts").param("page", "2").param("size", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.page").value(2))
            .andExpect(jsonPath("$.size").value(10));
  }

  @Test
  void rejectsNegativePage() throws Exception {
    mvc.perform(get("/accounts").param("page", "-1"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.title").value("Invalid pagination"))
            .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
  }

  @Test
  void rejectsSizeAboveTheCeiling() throws Exception {
    mvc.perform(get("/accounts").param("size", "201"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title").value("Invalid pagination"))
            .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
  }

  @Test
  void rejectsZeroSize() throws Exception {
    mvc.perform(get("/accounts").param("size", "0"))
            .andExpect(status().isBadRequest());
  }

  // ---------- GET /accounts/{id} ----------

  @Test
  void returnsOneAccountById() throws Exception {
    when(queryService.findById(ACCOUNT_ID))
            .thenReturn(new Account(ACCOUNT_ID, "Conta Corrente", "BRL", AccountType.ASSET));

    mvc.perform(get("/accounts/{id}", ACCOUNT_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(ACCOUNT_ID.toString()))
            .andExpect(jsonPath("$.name").value("Conta Corrente"))
            .andExpect(jsonPath("$.currency").value("BRL"))
            .andExpect(jsonPath("$.type").value("ASSET"));
  }

  @Test
  void getUnknownAccountBecomes404() throws Exception {
    when(queryService.findById(ACCOUNT_ID)).thenThrow(new AccountNotFoundException(ACCOUNT_ID));

    mvc.perform(get("/accounts/{id}", ACCOUNT_ID))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.title").value("Account not found"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
  }

  @Test
  void getMalformedUuidBecomes400() throws Exception {
    mvc.perform(get("/accounts/{id}", "nao-e-uuid"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
            .andExpect(jsonPath("$.message").value("Parameter could not be converted: id"));
  }

  // ---------- GET /accounts/{id}/balance ----------

  @Test
  void returnsBalanceAsCents() throws Exception {
    when(service.balanceOf(ACCOUNT_ID)).thenReturn(10_000L);

    mvc.perform(get("/accounts/{id}/balance", ACCOUNT_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountId").value(ACCOUNT_ID.toString()))
            .andExpect(jsonPath("$.balanceCents").value(10_000));
  }

  /** Conta inexistente na leitura é 404, não 422: o recurso pedido pela URL não existe. */
  @Test
  void unknownAccountBalanceBecomes404() throws Exception {
    when(service.balanceOf(ACCOUNT_ID)).thenThrow(new AccountNotFoundException(ACCOUNT_ID));

    mvc.perform(get("/accounts/{id}/balance", ACCOUNT_ID))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.title").value("Account not found"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
  }

  @Test
  void balanceMalformedUuidBecomes400() throws Exception {
    mvc.perform(get("/accounts/{id}/balance", "nao-e-uuid"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
  }
}
