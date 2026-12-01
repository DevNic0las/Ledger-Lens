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

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  @Autowired
  JdbcClient jdbc;

  /** 405: a rota existe, o método não. O Spring responde via {@code ErrorResponse}. */
  @Test
  void methodNotAllowedIsProblemJson() throws Exception {
    var response = send(HttpRequest.newBuilder(uri("/accounts"))
            .method("DELETE", HttpRequest.BodyPublishers.noBody()));

    assertProblem(response, 405);
  }

  /** 415: corpo enviado como texto onde o endpoint exige JSON. */
  @Test
  void unsupportedMediaTypeIsProblemJson() throws Exception {
    var response = send(HttpRequest.newBuilder(uri("/accounts"))
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofString("not json")));

    assertProblem(response, 415);
  }

  /** 404 de rota inexistente: sem handler amplo, quem responde é o {@code NoResourceFoundException}. */
  @Test
  void unknownRouteIsProblemJson() throws Exception {
    var response = send(HttpRequest.newBuilder(uri("/no-such-route")).GET());

    assertProblem(response, 404);
  }

  /** Erro de negócio (422): já passava pelo advice, mas nunca teve o content-type assertado. */
  @Test
  void businessRuleViolationIsProblemJson() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    var response = send(HttpRequest.newBuilder(uri("/transactions"))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "chave-problem")
            .POST(HttpRequest.BodyPublishers.ofString("""
                    {"description":"desbalanceada","entries":[
                      {"accountId":"%s","direction":"DEBIT","amountCents":100},
                      {"accountId":"%s","direction":"CREDIT","amountCents":900}
                    ]}
                    """.formatted(UUID.randomUUID(), UUID.randomUUID()))));

    assertProblem(response, 422);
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

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }
}
