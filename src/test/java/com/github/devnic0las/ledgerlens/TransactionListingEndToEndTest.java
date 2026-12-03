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
    return http.send(HttpRequest.newBuilder(uri(path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String description, UUID debit, UUID credit, String key)
          throws Exception {
    var body = """
            {"description":"%s","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":1000},
              {"accountId":"%s","direction":"CREDIT","amountCents":1000}]}
            """.formatted(description, debit, credit);
    return http.send(HttpRequest.newBuilder(uri("/transactions"))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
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
