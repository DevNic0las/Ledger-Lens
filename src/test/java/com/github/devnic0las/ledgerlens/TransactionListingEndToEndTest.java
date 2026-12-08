package com.github.devnic0las.ledgerlens;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /transactions} ponta a ponta: servidor real, Postgres real, transações criadas pela
 * própria API.
 *
 * <p>Os testes de repositório provam a ordenação e o keyset contra o banco. Aqui se prova o que
 * só a borda pode provar: que o token que o servidor emite é aceito de volta, que a paginação
 * completa não repete nem pula item pela API, e que não há {@code total} prometido.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class TransactionListingEndToEndTest {

  private static final Pattern ITEM_DESCRIPTION =
          Pattern.compile("\"description\":\"([^\"]+)\"");

  private static final Pattern NEXT_CURSOR =
          Pattern.compile("\"nextCursor\":\"([^\"]+)\"");

  /**
   * Credencial do usuário de teste (perfil `test`: demo/demo).
   *
   * <p>Vai como header {@code Authorization} em cada requisição, via {@code request(String)},
   * e não por {@code Authenticator}: o {@code Authenticator} do JDK só reage depois de um 401
   * <b>com {@code WWW-Authenticate}</b>, e o backend deixou de enviar esse header de propósito
   * (ele quebra clientes JavaScript no navegador). Sem challenge, o {@code Authenticator} nunca
   * autenticaria e todos os testes receberiam 401.
   */
  private static final String TEST_USER = "demo";
  private static final String TEST_PASSWORD = "demo";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  @Autowired
  JdbcClient jdbc;

  @Test
  void walksEveryTransactionAcrossPagesWithoutRepeatingOrSkipping() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    for (int i = 1; i <= 7; i++) {
      assertEquals(201, post("despesa " + i, checking, revenue, "e2e-" + i).statusCode());
    }

    var seen = new ArrayList<String>();
    String cursor = null;
    int pages = 0;
    do {
      var path = "/transactions?limit=3" + (cursor == null ? "" : "&cursor=" + cursor);
      var response = get(path);
      assertEquals(200, response.statusCode(), response.body());
      seen.addAll(descriptionsOf(response.body()));
      cursor = nextCursorOf(response.body());
      assertTrue(++pages < 10, "paginação não terminou");
    } while (cursor != null);

    assertEquals(3, pages, "7 itens em páginas de 3 dão 3 páginas");
    assertEquals(7, new LinkedHashSet<>(seen).size(), "nenhum item repetido: " + seen);
    assertEquals(7, seen.size(), "nenhum item pulado: " + seen);
  }

  /** A resposta não promete total: contar a tabela inteira anularia o ganho de paginar. */
  @Test
  void doesNotPromiseATotalCount() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    post("única", checking, revenue, "e2e-total");

    var body = get("/transactions").body();

    assertTrue(body.contains("\"items\""), body);
    assertTrue(!body.contains("\"total\""), "não deve haver total: " + body);
  }

  /** Cursor inválido pela borda real é 400 em problem+json, e não 500. */
  @Test
  void invalidCursorIs400ProblemJson() throws Exception {
    var response = get("/transactions?cursor=nao-e-cursor");

    assertEquals(400, response.statusCode());
    assertTrue(response.headers().firstValue("Content-Type").orElse("")
            .contains("application/problem+json"), "content-type: " + response.headers());
    assertTrue(response.body().contains("Invalid cursor"), response.body());
  }

  /** O extrato é leitura: listar não pode escrever nada. */
  @Test
  void listingWritesNothing() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    post("uma", checking, revenue, "e2e-read");

    var before = counts();
    get("/transactions?limit=10");
    var after = counts();

    assertEquals(before, after, "listar transações não pode alterar nenhuma tabela");
  }

  /** Extrato filtrado por conta: só as transações dela, uma vez cada. */
  @Test
  void filtersByAccountAcrossPages() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    var savings = anAccount("Poupança", "ASSET");

    for (int i = 1; i <= 4; i++) {
      assertEquals(201, post("corrente " + i, checking, revenue, "e2e-c" + i).statusCode());
    }
    for (int i = 1; i <= 3; i++) {
      assertEquals(201, post("poupanca " + i, savings, revenue, "e2e-p" + i).statusCode());
    }

    var body = get("/transactions?accountId=" + checking + "&limit=10").body();

    var descriptions = descriptionsOf(body);
    assertEquals(4, descriptions.size(), "só as transações da conta: " + body);
    assertTrue(descriptions.stream().allMatch(d -> d.startsWith("corrente")),
            "nada da outra conta pode vazar: " + descriptions);
  }

  /**
   * Transferência interna: dois lançamentos na mesma conta, uma linha no extrato.
   *
   * <p>É o caso que separa extrato de lista de lançamentos. A transação é criada pela API com
   * as duas contas, e a conta filtrada recebe um lançamento de cada lado.
   */
  @Test
  void anInternalTransferAppearsOnceInTheFilteredListing() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var savings = anAccount("Poupança", "ASSET");

    // Transferência: DÉBITO e CRÉDITO na mesma conta (saldo líquido zero, mas dois lançamentos).
    var transferBody = """
            {"description":"transferencia","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":500},
              {"accountId":"%s","direction":"CREDIT","amountCents":500}]}
            """.formatted(checking, checking);
    var created = http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "e2e-transfer")
            .POST(HttpRequest.BodyPublishers.ofString(transferBody))
            .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(201, created.statusCode(), created.body());

    var body = get("/transactions?accountId=" + checking).body();

    var descriptions = descriptionsOf(body);
    assertEquals(1, descriptions.size(), "a transação aparece uma vez: " + body);
    assertEquals("transferencia", descriptions.getFirst());
    assertTrue(body.contains("\"entries\""), body);
  }

  /** Conta inexistente é 404 em problem+json, não página vazia. */
  @Test
  void unknownAccountFilterIs404() throws Exception {
    var response = get("/transactions?accountId=" + UUID.randomUUID());

    assertEquals(404, response.statusCode(), response.body());
    assertTrue(response.headers().firstValue("Content-Type").orElse("")
            .contains("application/problem+json"), "content-type: " + response.headers());
  }

  /** Conta existente sem lançamento é 200 com items vazio — diferente de 404. */
  @Test
  void existingAccountWithoutTransactionsIs200WithEmptyItems() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var empty = anAccount("Conta Vazia", "ASSET");

    var response = get("/transactions?accountId=" + empty);

    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains("\"items\":[]"), response.body());
  }

  /** {@code GET /accounts} paginado: envelope com itens, página e total reais. */
  @Test
  void accountsEndpointReturnsAnEnvelopeWithRealTotal() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    for (String name : new String[]{"Aluguel", "Cinema", "Mercado"}) {
      anAccount(name, "EXPENSE");
    }

    var first = get("/accounts?page=0&size=2");
    assertEquals(200, first.statusCode(), first.body());
    assertTrue(first.body().contains("\"total\":3"), "total da tabela: " + first.body());
    assertTrue(first.body().contains("\"page\":0"), first.body());
    assertTrue(first.body().contains("\"Aluguel\""), first.body());

    var second = get("/accounts?page=1&size=2");
    assertEquals(200, second.statusCode(), second.body());
    assertTrue(second.body().contains("\"total\":3"),
            "o total não muda entre páginas: " + second.body());
    assertTrue(!second.body().contains("\"Aluguel\""),
            "a segunda página não repete a primeira: " + second.body());
    assertTrue(second.body().contains("\"Mercado\""), second.body());
  }

  /**
   * {@code GET /accounts} traz o saldo derivado de cada conta.
   *
   * <p>Ponta a ponta de propósito: prova a composição (aplicação + leitura em lote do ledger) e
   * o campo no JSON. Os dois saldos são escritos à mão no cenário: a conta de ativo fica com
   * {@code 1.000} de débito e {@code 400} de crédito, logo {@code 600}; a de receita recebe
   * {@code 600} de crédito, logo {@code 600} também (lado normal é crédito). A conta sem
   * lançamento vale {@code 0}.
   */
  @Test
  void accountsListingCarriesTheDerivedBalanceOfEachAccount() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    var expense = anAccount("Despesa", "EXPENSE");
    var untouched = anAccount("Conta Vazia", "LIABILITY");

    // 1ª: checking DÉBITO 1000 contra receita CRÉDITO 1000 -> checking 1000, receita 1000.
    assertEquals(201, postPair("pix", checking, revenue, 1000, "e2e-saldo-1").statusCode());
    // 2ª: despesa DÉBITO 400 contra checking CRÉDITO 400 -> despesa 400, checking 600.
    assertEquals(201, postPair("ajuste", expense, checking, 400, "e2e-saldo-2").statusCode());

    var response = get("/accounts?page=0&size=10");

    assertEquals(200, response.statusCode(), response.body());
    assertEquals(600, balanceOfAccountIn(response.body(), checking), response.body());
    assertEquals(1000, balanceOfAccountIn(response.body(), revenue), response.body());
    assertEquals(400, balanceOfAccountIn(response.body(), expense), response.body());
    assertEquals(0, balanceOfAccountIn(response.body(), untouched), response.body());
  }

  /**
   * O saldo do item da listagem é o mesmo de {@code /balance}, e não um número calculado na
   * borda: os dois caminhos precisam concordar para o front nunca mostrar dois valores.
   */
  @Test
  void listingBalanceAgreesWithTheBalanceEndpoint() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    assertEquals(201, post("pix", checking, revenue, "e2e-saldo-paridade").statusCode());

    var listing = get("/accounts?page=0&size=10").body();
    var single = get("/accounts/" + checking + "/balance").body();

    var fromListing = balanceOfAccountIn(listing, checking);
    var fromEndpoint = Long.parseLong(valueOf(single, "\"balanceCents\":(-?\\d+)"));
    assertEquals(fromEndpoint, fromListing,
            "lista e /balance precisam devolver o mesmo saldo: " + listing + " / " + single);
    assertEquals(1000, fromListing);
  }

  /**
   * Saldo de uma conta no JSON da listagem, lido pela posição fixa dos campos do item
   * ({@code id, name, currency, type, balanceCents}) — o record é a fonte dessa ordem.
   */
  private static long balanceOfAccountIn(String body, UUID accountId) {
    return Long.parseLong(valueOf(body,
            "\"id\":\"" + accountId + "\"\\s*,\\s*\"name\":\"[^\"]*\"\\s*,\\s*"
                    + "\"currency\":\"[^\"]*\"\\s*,\\s*\"type\":\"[^\"]*\"\\s*,\\s*"
                    + "\"balanceCents\":(-?\\d+)"));
  }

  private static String valueOf(String body, String regex) {
    var matcher = Pattern.compile(regex).matcher(body);
    assertTrue(matcher.find(), "padrão não encontrado no corpo: " + regex + " | " + body);
    return matcher.group(1);
  }

  /** Lança {@code debit} a débito e {@code credit} a crédito, com o valor informado. */
  private HttpResponse<String> postPair(String description, UUID debit, UUID credit, long cents,
                                        String key) throws Exception {
    var body = """
            {"description":"%s","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":%d},
              {"accountId":"%s","direction":"CREDIT","amountCents":%d}]}
            """.formatted(description, debit, cents, credit, cents);
    return http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
  }

  private List<String> counts() {
    return List.of(
            "SELECT count(*) FROM account",
            "SELECT count(*) FROM transaction",
            "SELECT count(*) FROM entry")
            .stream()
            .map(sql -> jdbc.sql(sql).query(Long.class).single().toString())
            .toList();
  }

  private static List<String> descriptionsOf(String body) {
    var matcher = ITEM_DESCRIPTION.matcher(body);
    var found = new ArrayList<String>();
    while (matcher.find()) {
      found.add(matcher.group(1));
    }
    return found;
  }

  private static String nextCursorOf(String body) {
    var matcher = NEXT_CURSOR.matcher(body);
    return matcher.find() ? matcher.group(1) : null;
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(request(path).GET().build(),
            HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String description, UUID debit, UUID credit, String key)
          throws Exception {
    var body = """
            {"description":"%s","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":1000},
              {"accountId":"%s","direction":"CREDIT","amountCents":1000}]}
            """.formatted(description, debit, credit);
    return http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
  }

  /** Builder de requisição já autenticado com o Basic do usuário de teste. */
  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(uri(path))
            .header("Authorization", basic());
  }

  private static String basic() {
    return "Basic " + java.util.Base64.getEncoder()
            .encodeToString((TEST_USER + ":" + TEST_PASSWORD).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private UUID anAccount(String name, String type) {
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, :type, 'BRL')")
            .param("id", id)
            .param("name", name)
            .param("type", type)
            .update();
    return id;
  }
}
