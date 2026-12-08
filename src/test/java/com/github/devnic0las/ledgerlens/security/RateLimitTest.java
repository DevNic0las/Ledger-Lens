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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rate limit por IP na borda HTTP real.
 *
 * <p>O filtro é ligado explicitamente (o perfil {@code test} o desliga para os demais testes),
 * com cota de sugestão reduzida a 3 por minuto e cota geral reduzida, para que o cenário de
 * 429 seja curto e determinístico.
 *
 * <p>O provedor de IA é um stub {@link Primary}: nenhum teste pode chamar provedor externo, e
 * aqui o objetivo é a cota, não a sugestão.
 *
 * <p>Os IPs são simulados pelo header {@code Forwarded}: com
 * {@code server.forward-headers-strategy=framework} o Spring reescreve a requisição a partir
 * dele, que é o mesmo mecanismo usado atrás do proxy do Render. Simular por header em vez de
 * abrir conexões de IPs distintos mantém o teste determinístico — e prova justamente o caminho
 * que a produção usa.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, RateLimitTest.StubSuggesterConfiguration.class})
@TestPropertySource(properties = {
        "ledgerlens.rate-limit.enabled=true",
        "ledgerlens.rate-limit.suggest-account-per-minute=3",
        "ledgerlens.rate-limit.default-per-minute=4"
})
class RateLimitTest {

  private static final String USUARIO = "demo";
  private static final String SENHA = "demo";
  private static final String IP_A = "203.0.113.10";
  private static final String IP_B = "203.0.113.20";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  /** Stub do provedor: devolve sempre "sem sugestão", sem rede e sem chave. */
  @TestConfiguration(proxyBeanMethods = false)
  static class StubSuggesterConfiguration {

    @Bean
    @Primary
    AccountSuggester stubAccountSuggester() {
      return (description, accounts) -> Suggestion.empty();
    }
  }

  /** A quarta chamada no mesmo minuto, do mesmo IP, recebe 429 em problem+json com Retry-After. */
  @Test
  void sextaChamadaAoSuggestNoMesmoMinutoRecebe429() throws Exception {
    HttpRequest request = HttpRequest.newBuilder(uri("/transactions/suggest-account"))
            .header("Content-Type", "application/json")
            .header("Authorization", basic())
            .header("Forwarded", "for=" + IP_A)
            .POST(HttpRequest.BodyPublishers.ofString("{\"description\":\"padaria\"}"))
            .build();

    // Cota de 3: as três primeiras passam, a quarta estoura.
    for (int attempt = 1; attempt <= 3; attempt++) {
      var accepted = http.send(request, HttpResponse.BodyHandlers.ofString());
      assertTrue(accepted.statusCode() != 429,
              "chamada " + attempt + " não deveria estourar a cota, veio " + accepted.statusCode());
    }

    var limited = http.send(request, HttpResponse.BodyHandlers.ofString());

    assertEquals(429, limited.statusCode(), limited.body());
    var retryAfter = limited.headers().firstValue("Retry-After");
    assertTrue(retryAfter.isPresent(), "429 precisa trazer Retry-After");
    assertTrue(Long.parseLong(retryAfter.get()) > 0, "Retry-After deve ser positivo: " + retryAfter.get());

    var contentType = limited.headers().firstValue("content-type").orElse("");
    assertTrue(contentType.contains("application/problem+json"), "content-type: " + contentType);
    assertTrue(limited.body().contains("\"title\""), limited.body());
    assertTrue(limited.body().contains("\"detail\""), limited.body());
    // O front decide por code que precisa esperar; o texto do detail não é contrato.
    assertTrue(limited.body().contains("\"code\":\"RATE_LIMITED\""), limited.body());
    assertTrue(limited.body().contains("\"retryAfterSeconds\""), limited.body());
  }

  /** Buckets são por IP: um IP novo tem cota cheia mesmo com outro já estourado. */
  @Test
  void ipsDiferentesTemBucketsIndependentes() throws Exception {
    String ipEstourado = "203.0.113.31";
    String ipNovo = "203.0.113.32";

    for (int attempt = 0; attempt < 3; attempt++) {
      http.send(suggestRequest(ipEstourado), HttpResponse.BodyHandlers.ofString());
    }
    var limited = http.send(suggestRequest(ipEstourado), HttpResponse.BodyHandlers.ofString());
    assertEquals(429, limited.statusCode(), "o IP esgotado deveria ser 429");

    var outroIp = http.send(suggestRequest(ipNovo), HttpResponse.BodyHandlers.ofString());
    assertTrue(outroIp.statusCode() != 429,
            "IP diferente não pode herdar a cota de outro, veio " + outroIp.statusCode());
  }

  /** As duas categorias de balde são independentes: gastar extrato não consome cota de sugestão. */
  @Test
  void categoriaDeSugestaoNaoConsomeCotaGeral() throws Exception {
    String ip = "203.0.113.41";

    // Cota geral é 4; estoura com 5 leituras.
    for (int attempt = 0; attempt < 4; attempt++) {
      http.send(getRequest("/accounts", ip), HttpResponse.BodyHandlers.ofString());
    }
    var limitedGeneral = http.send(getRequest("/accounts", ip), HttpResponse.BodyHandlers.ofString());
    assertEquals(429, limitedGeneral.statusCode(), "a cota geral deveria estar esgotada");

    var suggest = http.send(suggestRequest(ip), HttpResponse.BodyHandlers.ofString());
    assertTrue(suggest.statusCode() != 429,
            "a cota de sugestão é outro balde, veio " + suggest.statusCode());
  }

  /** O health fica fora do rate limit mesmo depois de o IP estourar a cota geral. */
  @Test
  void healthNaoEntraNoRateLimit() throws Exception {
    String ip = "203.0.113.51";

    for (int attempt = 0; attempt < 6; attempt++) {
      http.send(getRequest("/accounts", ip), HttpResponse.BodyHandlers.ofString());
    }

    var health = http.send(getRequest("/actuator/health", ip), HttpResponse.BodyHandlers.ofString());

    assertEquals(200, health.statusCode(), health.body());
    assertTrue(health.body().contains("UP"), health.body());
  }

  /** Sem credencial a requisição já é 401 e não consome cota: o filtro roda antes, mas o
   * balde por IP é consumido de qualquer forma — o importante é que o 401 não vira 429. */
  @Test
  void bugDeCotaNaoMascaraAutenticacao() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/accounts"))
            .header("Forwarded", "for=203.0.113.61")
            .GET()
            .build(), HttpResponse.BodyHandlers.ofString());

    assertEquals(401, response.statusCode(), response.body());
  }

  private HttpRequest suggestRequest(String ip) {
    return HttpRequest.newBuilder(uri("/transactions/suggest-account"))
            .header("Content-Type", "application/json")
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .POST(HttpRequest.BodyPublishers.ofString("{\"description\":\"padaria\"}"))
            .build();
  }

  private HttpRequest getRequest(String path, String ip) {
    return HttpRequest.newBuilder(uri(path))
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .GET()
            .build();
  }

  private String basic() {
    return "Basic " + Base64.getEncoder()
            .encodeToString((USUARIO + ":" + SENHA).getBytes(StandardCharsets.UTF_8));
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }
}
