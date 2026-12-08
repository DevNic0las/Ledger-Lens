package com.github.devnic0las.ledgerlens.security;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CORS na borda HTTP real.
 *
 * <p>A origem permitida é a do front de dev ({@code http://localhost:5173}); a proibida é
 * qualquer outra. O que este teste cobre é o que o navegador exige e o que a ordem dos filtros
 * pode quebrar:
 *
 * <ul>
 *   <li>preflight responde sem login (o navegador não manda {@code Authorization} no OPTIONS);</li>
 *   <li>origem não permitida não recebe {@code Access-Control-Allow-Origin};</li>
 *   <li>o {@code 401} e o {@code 429} de origem permitida <b>também</b> carregam
 *       {@code Access-Control-Allow-Origin} — sem isso o navegador transforma o erro real em
 *       "erro de rede" e o app não consegue mostrar a mensagem;</li>
 *   <li>o {@code 429} expõe {@code Retry-After} e {@code X-RateLimit-Remaining}, que o front lê;</li>
 *   <li>preflight não consome cota do rate limit.</li>
 * </ul>
 *
 * <p>O rate limit é ligado com cota geral pequena para o cenário de {@code 429} ser curto, e o
 * provedor de IA é um stub — nenhum teste chama provedor externo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, SecurityCorsTest.StubSuggesterConfiguration.class})
@TestPropertySource(properties = {
        "ledgerlens.cors.allowed-origins=http://localhost:5173",
        "ledgerlens.rate-limit.enabled=true",
        "ledgerlens.rate-limit.default-per-minute=3",
        "ledgerlens.rate-limit.suggest-account-per-minute=50"
})
class SecurityCorsTest {

  private static final String ORIGEM_PERMITIDA = "http://localhost:5173";
  private static final String ORIGEM_PROIBIDA = "https://evil.example";
  private static final String USUARIO = "demo";
  private static final String SENHA = "demo";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  /** Stub do provedor: nenhuma chamada externa, o interesse aqui é CORS. */
  @TestConfiguration(proxyBeanMethods = false)
  static class StubSuggesterConfiguration {

    @Bean
    @Primary
    AccountSuggester stubAccountSuggester() {
      return (description, accounts) -> Suggestion.empty();
    }
  }

  @Test
  void preflightDeOrigemPermitidaRespondeSemLogin() throws Exception {
    var response = preflight(ORIGEM_PERMITIDA, "GET");

    assertTrue(response.statusCode() == 200 || response.statusCode() == 204,
            "preflight deveria ser 200/204, veio " + response.statusCode());
    assertEquals(ORIGEM_PERMITIDA, allowOrigin(response).orElse(null));
    assertTrue(allowHeaders(response).toLowerCase().contains("authorization"),
            "Access-Control-Allow-Headers deveria conter Authorization: " + allowHeaders(response));
    // Idempotency-Key é exigido pelo POST /transactions.
    assertTrue(allowHeaders(response).toLowerCase().contains("idempotency-key"),
            "Access-Control-Allow-Headers deveria conter Idempotency-Key: " + allowHeaders(response));
  }

  /**
   * O preflight de <b>POST /transactions</b> — a chamada da tela de lançamento — precisa
   * liberar exatamente os três headers que a requisição real envia, e liberar também o método
   * POST. É o preflight que o navegador faz antes de gravar; se um header faltar aqui, o
   * `fetch` real nem sai e o erro só aparece no console, sem resposta do servidor.
   *
   * <p>Também prova que o preflight passa <b>sem autenticação</b>: o navegador não manda
   * `Authorization` no `OPTIONS`.
   */
  @Test
  void preflightDePostTransactionsLiberaOsTresHeadersSemLogin() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/transactions"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", ORIGEM_PERMITIDA)
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "Authorization, Content-Type, Idempotency-Key")
            .header("Forwarded", "for=203.0.113.120")
            .build(), HttpResponse.BodyHandlers.ofString());

    assertTrue(response.statusCode() == 200 || response.statusCode() == 204,
            "preflight de POST /transactions deveria ser 200/204, veio " + response.statusCode());

    assertEquals(ORIGEM_PERMITIDA, allowOrigin(response).orElse(null));
    var allowed = allowHeaders(response).toLowerCase();
    assertTrue(allowed.contains("authorization"), "faltou Authorization: " + allowed);
    assertTrue(allowed.contains("content-type"), "faltou Content-Type: " + allowed);
    assertTrue(allowed.contains("idempotency-key"), "faltou Idempotency-Key: " + allowed);

    var methods = response.headers().firstValue("Access-Control-Allow-Methods").orElse("").toLowerCase();
    assertTrue(methods.contains("post"), "o preflight precisa liberar POST: " + methods);

    // Retry-After e X-RateLimit-Remaining são lidos pelo JS no 429: precisam ser expostos.
    var exposed = response.headers().firstValue("Access-Control-Expose-Headers").orElse("").toLowerCase();
    assertTrue(exposed.contains("retry-after"), "faltou expor Retry-After: " + exposed);
    assertTrue(exposed.contains("x-ratelimit-remaining"),
            "faltou expor X-RateLimit-Remaining: " + exposed);
  }

  /**
   * Origem liberada que não está na lista não recebe {@code Allow-Origin} no preflight de POST
   * — e o preflight não é autenticado, então a recusa vem do CORS, não do 401.
   */
  @Test
  void preflightDePostTransactionsDeOrigemProibidaNaoLiberaHeaders() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/transactions"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", ORIGEM_PROIBIDA)
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "Authorization, Content-Type, Idempotency-Key")
            .build(), HttpResponse.BodyHandlers.ofString());

    assertTrue(allowOrigin(response).isEmpty(),
            "origem proibida não pode receber Allow-Origin: " + allowOrigin(response).orElse(""));
  }


  @Test
  void origemNaoPermitidaNaoRecebeAllowOrigin() throws Exception {
    var response = preflight(ORIGEM_PROIBIDA, "GET");

    assertTrue(allowOrigin(response).isEmpty(),
            "origem não liberada não pode receber Allow-Origin, veio: " + allowOrigin(response).orElse(""));
  }

  /** O 401 de origem permitida precisa do Allow-Origin, senão o navegador esconde o erro. */
  @Test
  void unauthorizedDeOrigemPermitidaTemAllowOrigin() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/accounts"))
            .header("Origin", ORIGEM_PERMITIDA)
            .GET()
            .build(), HttpResponse.BodyHandlers.ofString());

    assertEquals(401, response.statusCode());
    assertEquals(ORIGEM_PERMITIDA, allowOrigin(response).orElse(null),
            "o 401 precisa de Access-Control-Allow-Origin para o app ver o erro");
  }

  /**
   * O 429 precisa de Allow-Origin (senão é erro de rede) e de Expose-Headers com Retry-After
   * (senão o JS não lê quanto esperar). Este teste depende da ordem dos filtros: se o
   * rate limit rodasse antes do CORS, o Allow-Origin sumiria.
   */
  @Test
  void tooManyRequestsDeOrigemPermitidaTemAllowOriginEExposeRetryAfter() throws Exception {
    String ip = "203.0.113.77";

    // Cota geral é 3; a 4ª leitura estoura.
    for (int attempt = 0; attempt < 3; attempt++) {
      var accepted = http.send(getWithOrigin("/accounts", ip), HttpResponse.BodyHandlers.ofString());
      assertTrue(accepted.statusCode() != 429,
              "chamada " + (attempt + 1) + " não deveria estourar a cota, veio " + accepted.statusCode());
    }

    var limited = http.send(getWithOrigin("/accounts", ip), HttpResponse.BodyHandlers.ofString());

    assertEquals(429, limited.statusCode(), limited.body());
    assertEquals(ORIGEM_PERMITIDA, allowOrigin(limited).orElse(null),
            "o 429 precisa de Access-Control-Allow-Origin, senão o navegador mostra erro de rede");
    var exposed = limited.headers().firstValue("Access-Control-Expose-Headers").orElse("").toLowerCase();
    assertTrue(exposed.contains("retry-after"),
            "Access-Control-Expose-Headers deveria expor Retry-After: " + exposed);
    assertTrue(exposed.contains("x-ratelimit-remaining"),
            "Access-Control-Expose-Headers deveria expor X-RateLimit-Remaining: " + exposed);
    assertTrue(limited.headers().firstValue("Retry-After").isPresent());
  }

  /** Preflight não consome cota: muitos OPTIONS não podem consumir a cota geral de 3. */
  @Test
  void preflightNaoConsomeRateLimit() throws Exception {
    String ip = "203.0.113.88";

    for (int attempt = 0; attempt < 10; attempt++) {
      var preflight = preflight(ORIGEM_PERMITIDA, "GET", ip);
      assertTrue(preflight.statusCode() < 400,
              "preflight deveria passar, veio " + preflight.statusCode());
    }

    // Se os 10 preflights tivessem consumido cota (3), esta chamada já viria 429.
    var get = http.send(getWithOrigin("/accounts", ip), HttpResponse.BodyHandlers.ofString());

    assertTrue(get.statusCode() != 429,
            "preflight não pode consumir a cota geral, veio " + get.statusCode());
  }

  /**
   * O preflight de <b>POST /transactions</b> também não consome cota — é o caso da tela: cada
   * lançamento é precedido de um OPTIONS. Se o preflight pagasse cota, gastar a cota geral (3
   * neste teste) aconteceria no dobro da velocidade, porque a mesma chamada custaria duas
   * (preflight + requisição real).
   */
  @Test
  void preflightDePostTransactionsNaoConsomeCota() throws Exception {
    String ip = "203.0.113.89";

    for (int attempt = 0; attempt < 10; attempt++) {
      var preflight = http.send(HttpRequest.newBuilder(uri("/transactions"))
              .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
              .header("Origin", ORIGEM_PERMITIDA)
              .header("Access-Control-Request-Method", "POST")
              .header("Access-Control-Request-Headers", "Authorization, Content-Type, Idempotency-Key")
              .header("Forwarded", "for=" + ip)
              .build(), HttpResponse.BodyHandlers.ofString());
      assertTrue(preflight.statusCode() < 400,
              "preflight " + (attempt + 1) + " deveria passar, veio " + preflight.statusCode());
    }

    // A cota geral continua cheia: uma requisição real não pode vir 429.
    var real = http.send(HttpRequest.newBuilder(uri("/accounts"))
            .header("Origin", ORIGEM_PERMITIDA)
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .GET()
            .build(), HttpResponse.BodyHandlers.ofString());

    assertTrue(real.statusCode() != 429,
            "preflight de POST não pode consumir a cota da requisição real, veio " + real.statusCode());
  }

  private HttpResponse<String> preflight(String origin, String method) throws Exception {
    return preflight(origin, method, "203.0.113.99");
  }

  private HttpResponse<String> preflight(String origin, String method, String ip) throws Exception {
    return http.send(HttpRequest.newBuilder(uri("/accounts"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", origin)
            .header("Access-Control-Request-Method", method)
            .header("Access-Control-Request-Headers", "Authorization, Idempotency-Key")
            .header("Forwarded", "for=" + ip)
            .build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpRequest getWithOrigin(String path, String ip) {
    return HttpRequest.newBuilder(uri(path))
            .header("Origin", ORIGEM_PERMITIDA)
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .GET()
            .build();
  }

  private String basic() {
    return "Basic " + Base64.getEncoder()
            .encodeToString((USUARIO + ":" + SENHA).getBytes(StandardCharsets.UTF_8));
  }

  private static Optional<String> allowOrigin(HttpResponse<String> response) {
    return response.headers().firstValue("Access-Control-Allow-Origin");
  }

  private static String allowHeaders(HttpResponse<String> response) {
    return response.headers().firstValue("Access-Control-Allow-Headers").orElse("");
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }
}
