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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ponta a ponta pela borda HTTP, com servidor real e Postgres real: as regras que só existem
 * no domínio (balanceamento, idempotência) e as que só existem na borda (status HTTP,
 * {@code ProblemDetail}) só são provadas juntas aqui.
 *
 * <p>Usa o {@link HttpClient} do JDK em vez do cliente de teste do Spring: o alvo é o
 * contrato HTTP, e um cliente neutro não deixa dúvida sobre quem montou a requisição.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ApiEndToEndTest {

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
  void postsOnceThenAnswersTheOriginalOnRetryAndServesTheBalance() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    var body = body("Pix e2e", checking, revenue, 10_000);

    var first = post(body, "chave-e2e");
    var retry = post(body, "chave-e2e");

    assertEquals(201, first.statusCode());
    assertEquals(200, retry.statusCode());
    assertEquals(idOf(first.body()), idOf(retry.body()),
            "o retry devolve a transação original, não uma nova");

    var balance = get("/accounts/" + checking + "/balance");
    assertEquals(200, balance.statusCode());
    assertTrue(balance.body().contains("\"balanceCents\":10000"), balance.body());
  }

  /** Mesma chave com descrição diferente: 409, não 200 silencioso. */
  @Test
  void sameKeyWithDifferentDescriptionIs409() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");

    assertEquals(201, post(body("Pix e2e", checking, revenue, 10_000), "chave-e2e").statusCode());

    assertEquals(409, post(body("Pix outra", checking, revenue, 10_000), "chave-e2e").statusCode());
  }

  @Test
  void missingAccountsAre422ListingTheIdsAndTheCode() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var unknown = UUID.randomUUID();
    var revenue = anAccount("Conta Receita", "REVENUE");

    var response = post(body("Pix e2e", unknown, revenue, 10_000), "chave-e2e");

    assertEquals(422, response.statusCode());
    assertTrue(response.body().contains(unknown.toString()), response.body());
    // O front decide por code: o mesmo 422 cobre quatro violações diferentes.
    assertProblemCode(response, "TRANSACTION_ACCOUNT_NOT_FOUND");
    assertTrue(response.body().contains("\"missingAccountIds\""), response.body());
  }

  /** Desbalanceada e menos de dois lançamentos são 422 distintos, com code próprio. */
  @Test
  void unbalancedAndTooFewEntriesHaveDistinctCodes() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");

    var unbalanced = post("""
            {"description":"Torta","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":500},
              {"accountId":"%s","direction":"CREDIT","amountCents":400}]}
            """.formatted(checking, revenue), "chave-e2e-torta");

    assertEquals(422, unbalanced.statusCode(), unbalanced.body());
    assertProblemCode(unbalanced, "TRANSACTION_UNBALANCED");

    var tooFew = post("""
            {"description":"Um lado só","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":500}]}
            """.formatted(checking), "chave-e2e-um-lado");

    assertEquals(422, tooFew.statusCode(), tooFew.body());
    assertProblemCode(tooFew, "TRANSACTION_TOO_FEW_ENTRIES");
    assertTrue(tooFew.body().contains("at least two entries"), tooFew.body());
  }

  /** Conflito de idempotência é 409 com code; retry idêntico é 200 sem code. */
  @Test
  void idempotencyConflictCarriesItsCode() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");
    assertEquals(201, post(body("Pix e2e", checking, revenue, 10_000), "chave-e2e").statusCode());

    var conflict = post(body("Pix outra", checking, revenue, 10_000), "chave-e2e");

    assertEquals(409, conflict.statusCode());
    assertProblemCode(conflict, "IDEMPOTENCY_KEY_CONFLICT");
  }

  /** Pedido malformado na borda real tem code; não é só status. */
  @Test
  void missingHeaderAndMalformedBodyCarryDistinctCodes() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");

    var noHeader = http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body("Pix", checking, revenue, 100)))
            .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(400, noHeader.statusCode(), noHeader.body());
    assertProblemCode(noHeader, "MISSING_HEADER");

    var malformed = http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "chave-e2e-malformada")
            .POST(HttpRequest.BodyPublishers.ofString("{ \"description\": "))
            .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(400, malformed.statusCode(), malformed.body());
    assertProblemCode(malformed, "MALFORMED_REQUEST_BODY");
  }

  @Test
  void unbalancedIs422AndMissingHeaderIs400() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");

    var unbalanced = """
            {"description":"Torta","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":500},
              {"accountId":"%s","direction":"CREDIT","amountCents":400}]}
            """.formatted(checking, revenue);

    assertEquals(422, post(unbalanced, "chave-e2e").statusCode());

    var noHeader = http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body("Pix", checking, revenue, 100)))
            .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(400, noHeader.statusCode());
  }

  @Test
  void unknownAccountBalanceIs404WithItsCode() throws Exception {
    var response = get("/accounts/" + UUID.randomUUID() + "/balance");

    assertEquals(404, response.statusCode());
    assertProblemCode(response, "ACCOUNT_NOT_FOUND");
  }

  /** Sem credencial: 401 em problem+json, com code e SEM WWW-Authenticate. */
  @Test
  void unauthenticatedRequestIs401ProblemJsonWithCode() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/accounts")).GET().build(),
            HttpResponse.BodyHandlers.ofString());

    assertEquals(401, response.statusCode());
    assertEquals("application/problem+json",
            response.headers().firstValue("Content-Type").orElse(""));
    assertProblemCode(response, "UNAUTHORIZED");
    assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty(),
            "o 401 não deve trazer WWW-Authenticate");
  }

  /**
   * Erro inesperado é {@code 500} e a resposta não carrega detalhe interno: nada de stack
   * trace, nome de exceção ou mensagem de código. Para forçar o caminho sem mexer no
   * controller, a linha insere uma conta que o construtor do domínio recusaria — um estado
   * impossível pelo caminho normal, que é exatamente o que 500 significa.
   */
  @Test
  void unexpectedErrorIs500WithoutLeakingInternals() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, 'Caixa', 'ASSET', 'brl')")
            .param("id", id)
            .update();

    var response = get("/accounts/" + id);

    assertEquals(500, response.statusCode(), response.body());
    var body = response.body();
    assertFalse(body.contains("IllegalArgumentException"), body);
    assertFalse(body.contains("java."), body);
    assertFalse(body.contains("at com.github"), body);
    assertFalse(body.contains("Account currency"), body);
    assertFalse(body.toLowerCase().contains("exception"), body);
  }

  /**
   * O {@code Location} do {@code 201} tem que ser seguível: criar a conta, ler a URL anunciada
   * e receber a mesma conta de volta. Sem o GET, um {@code Location} apontando para o lugar
   * errado (o saldo, por exemplo) passaria no teste.
   */
  @Test
  void createsAccountThroughTheApiAndUsesTheGeneratedId() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    var created = http.send(request("/accounts")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"name\":\"Caixa\",\"currency\":\"BRL\",\"type\":\"ASSET\"}"))
            .build(), HttpResponse.BodyHandlers.ofString());

    assertEquals(201, created.statusCode());

    var location = created.headers().firstValue("Location").orElseThrow();
    assertEquals("/accounts/" + idOf(created.body()), location);

    var fetched = get(location);
    assertEquals(200, fetched.statusCode(), fetched.body());
    assertTrue(fetched.body().contains("\"id\":\"" + idOf(created.body()) + "\""), fetched.body());
    assertTrue(fetched.body().contains("\"name\":\"Caixa\""), fetched.body());
    assertTrue(fetched.body().contains("\"currency\":\"BRL\""), fetched.body());
    assertTrue(fetched.body().contains("\"type\":\"ASSET\""), fetched.body());
  }

  /** O conflito de `(name, currency)` vem da constraint, não de pré-consulta. */
  @Test
  void duplicateAccountIs409() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var create = request("/accounts")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"name\":\"Caixa\",\"currency\":\"BRL\",\"type\":\"ASSET\"}"))
            .build();

    http.send(create, HttpResponse.BodyHandlers.ofString());
    var duplicate = http.send(create, HttpResponse.BodyHandlers.ofString());

    assertEquals(409, duplicate.statusCode());
  }

  private HttpResponse<String> post(String body, String idempotencyKey) throws Exception {
    return http.send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", idempotencyKey)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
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

  private static String body(String description, UUID debit, UUID credit, long cents) {
    return """
            {"description":"%s","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":%d},
              {"accountId":"%s","direction":"CREDIT","amountCents":%d}]}
            """.formatted(description, debit, cents, credit, cents);
  }

  /**
   * Fixa {@code code} no corpo sem trazer uma árvore JSON: é o campo que o front usa para
   * decidir, e um erro de digitação nele quebraria a tela sem quebrar status nenhum.
   */
  private static void assertProblemCode(HttpResponse<String> response, String code) {
    assertEquals("application/problem+json",
            response.headers().firstValue("Content-Type").orElse(""),
            "content-type: " + response.headers());
    assertTrue(response.body().contains("\"code\":\"" + code + "\""),
            "esperava code " + code + ", veio: " + response.body());
    assertTrue(response.body().contains("\"message\":"),
            "todo erro com code precisa de message: " + response.body());
  }

  /** Extrai o campo {@code id} da transação sem trazer uma árvore JSON só para isso. */
  private static String idOf(String json) {
    var start = json.indexOf("\"id\":\"") + 6;
    return json.substring(start, json.indexOf('"', start));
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
