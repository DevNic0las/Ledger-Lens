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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Erros que <b>nenhum</b> handler do projeto trata: método errado, media type errado, rota
 * inexistente. Eles não passam pelo {@code ApiExceptionHandler}, então o formato deles é
 * decidido pelo Spring — e é exatamente por isso que precisam de teste próprio.
 *
 * <p>O contrato que estes testes fixam: todo erro sai em RFC 9457
 * ({@code application/problem+json}), inclusive os do framework. Sem
 * {@code spring.mvc.problemdetails.enabled} o Boot responde no formato legado
 * ({@code timestamp/error/path}), então uma promessa do README ficaria sem prova.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ProblemDetailsEndToEndTest {

  private static final String PROBLEM_JSON = "application/problem+json";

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

  /** 405: a rota existe, o método não. O Spring responde via {@code ErrorResponse}. */
  @Test
  void methodNotAllowedIsProblemJson() throws Exception {
    var response = send(request("/accounts")
            .method("DELETE", HttpRequest.BodyPublishers.noBody()));

    assertProblem(response, 405);
  }

  /** 415: corpo enviado como texto onde o endpoint exige JSON. */
  @Test
  void unsupportedMediaTypeIsProblemJson() throws Exception {
    var response = send(request("/accounts")
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofString("not json")));

    assertProblem(response, 415);
  }

  /** 404 de rota inexistente: sem handler amplo, quem responde é o {@code NoResourceFoundException}. */
  @Test
  void unknownRouteIsProblemJson() throws Exception {
    var response = send(request("/no-such-route").GET());

    assertProblem(response, 404);
  }

  /** Erro de negócio (422): já passava pelo advice, mas nunca teve o content-type assertado. */
  @Test
  void businessRuleViolationIsProblemJson() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    var response = send(request("/transactions")
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "chave-problem")
            .POST(HttpRequest.BodyPublishers.ofString("""
                    {"description":"desbalanceada","entries":[
                      {"accountId":"%s","direction":"DEBIT","amountCents":100},
                      {"accountId":"%s","direction":"CREDIT","amountCents":900}
                    ]}
                    """.formatted(UUID.randomUUID(), UUID.randomUUID()))));

    assertProblem(response, 422);
    // Erro de negócio agora carrega code + message; os do framework não carregam e seguem
    // sendo identificados pelo status.
    assertTrue(response.body().contains("\"code\":\"TRANSACTION_UNBALANCED\""), response.body());
    assertTrue(response.body().contains("\"message\":"), response.body());
  }

  /**
   * O {@code 500} é a exceção conhecida e <b>deliberada</b>: a propriedade
   * {@code spring.mvc.problemdetails.enabled} cobre os {@code ErrorResponse} do Spring MVC
   * (405, 415, 406, rota inexistente), mas um erro não tratado vai para o
   * {@code BasicErrorController}, fora daquele handler. Ele continua em {@code application/json}
   * no formato {@code timestamp/status/error/path}.
   *
   * <p>Este teste fixa as duas metades: o formato legado <b>e</b> a ausência de vazamento
   * interno. Se algum dia o 500 passar a sair em {@code problem+json}, o teste falha e a
   * decisão volta à mesa — em vez de a documentação divergir do comportamento em silêncio.
   */
  @Test
  void unexpectedErrorStaysLegacyJsonWithoutLeakingInternals() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, 'Caixa', 'ASSET', 'brl')")
            .param("id", id)
            .update();

    var response = send(request("/accounts/" + id).GET());

    assertEquals(500, response.statusCode(), response.body());
    var contentType = response.headers().firstValue("Content-Type").orElse("");
    assertTrue(contentType.contains("application/json"),
            "500 deveria seguir no formato legado, veio: " + contentType);
    var body = response.body();
    assertTrue(body.contains("\"status\":500"), "corpo sem status: " + body);
    assertTrue(!body.contains("java.") && !body.contains("at com.github")
                    && !body.contains("Account currency") && !body.toLowerCase().contains("exception"),
            "500 vazou detalhe interno: " + body);
  }

  /**
   * Toda resposta de erro precisa declarar o tipo e ter o campo {@code status} do RFC 9457.
   * O corpo legado do Boot não tem {@code status}/{@code detail} no mesmo formato, então os
   * dois sinais juntos separam RFC 9457 de "JSON qualquer".
   */
  private static void assertProblem(HttpResponse<String> response, int expectedStatus) {
    assertEquals(expectedStatus, response.statusCode(), response.body());
    var contentType = response.headers().firstValue("Content-Type").orElse("");
    assertTrue(contentType.contains(PROBLEM_JSON),
            "esperava " + PROBLEM_JSON + " para " + expectedStatus + ", veio: " + contentType
                    + " | corpo: " + response.body());
    assertTrue(response.body().contains("\"status\":" + expectedStatus),
            "corpo sem o campo status do RFC 9457: " + response.body());
  }

  private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
    return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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
}
