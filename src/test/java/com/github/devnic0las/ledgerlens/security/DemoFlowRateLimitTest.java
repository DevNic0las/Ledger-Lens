package com.github.devnic0las.ledgerlens.security;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * O rate limit <b>com as cotas padrão de produção</b>, no cenário de uso da tela de lançamento.
 *
 * <p>Os demais testes de rate limit reduzem as cotas para o 429 caber em poucas chamadas. Aqui
 * é o contrário: as cotas são as versionadas (5/min em suggest-account, 60/min no resto, ver
 * {@code application.yaml}) e o que se prova é que <b>uma sequência normal de demo não recebe
 * 429</b>. Se alguém baixar o default, este teste falha — que é o ponto: o front faz uma
 * sugestão por descrição e precisa de folga para listar contas e postar transações.
 *
 * <p>O provedor de IA é um stub {@link Primary}: nenhum teste chama provedor externo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, DemoFlowRateLimitTest.StubSuggesterConfiguration.class})
// Só liga o filtro: as cotas ficam nos defaults versionados do application.yaml.
@TestPropertySource(properties = "ledgerlens.rate-limit.enabled=true")
class DemoFlowRateLimitTest {

  private static final String USUARIO = "demo";
  private static final String SENHA = "demo";

  /** IP simulado: cada teste usa o seu para não herdar balde de outro. */
  private static final String IP_DEMO = "198.51.100.10";
  private static final String IP_ESTOURO = "198.51.100.20";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  @Autowired
  JdbcClient jdbc;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
  }

  /** Stub do provedor: devolve sempre "sem sugestão", sem rede e sem chave. */
  @TestConfiguration(proxyBeanMethods = false)
  static class StubSuggesterConfiguration {

    @Bean
    @Primary
    AccountSuggester stubAccountSuggester() {
      return (description, accounts) -> Suggestion.empty();
    }
  }

  /**
   * Sequência realista da tela, com as cotas padrão: 1 sugestão, ~10 GETs (listar contas e
   * extrato) e 2 POSTs de transação, tudo do mesmo IP. Nada pode ser 429 — com 60/min de cota
   * geral e 5/min de sugestão, há folga de sobra.
   *
   * <p>Também confere que as respostas aceitas trazem {@code X-RateLimit-Remaining}, que é como
   * o front sabe que está perto do limite.
   */
  @Test
  void sequenciaNormalDaDemoNaoRecebe429ComAsCotasPadrao() throws Exception {
    var checking = anAccount("Conta Corrente", "ASSET");
    var revenue = anAccount("Conta Receita", "REVENUE");

    var suggest = send(suggestRequest(IP_DEMO));
    assertEquals(200, suggest.statusCode(), "a sugestão da tela não pode ser limitada: " + suggest.body());
    assertTrue(suggest.headers().firstValue("X-RateLimit-Remaining").isPresent(),
            "resposta aceita precisa expor X-RateLimit-Remaining");

    // ~10 leituras: o plano de contas e o extrato, que a tela recarrega ao abrir e ao lançar.
    for (int i = 0; i < 10; i++) {
      var listing = send(getRequest(i % 2 == 0 ? "/accounts?page=0&size=50" : "/transactions?limit=25", IP_DEMO));
      assertEquals(200, listing.statusCode(),
              "leitura " + (i + 1) + " da demo não pode ser limitada: " + listing.body());
    }

    // 2 lançamentos, cada um com sua chave de idempotência gerada pelo front.
    for (int i = 1; i <= 2; i++) {
      var posted = send(postRequest(checking, revenue, "demo-" + i, IP_DEMO));
      assertEquals(201, posted.statusCode(),
              "lançamento " + i + " da demo não pode ser limitado: " + posted.body());
    }

    // A sugestão continua disponível: a cota é 5/min e só uma foi usada.
    for (int i = 2; i <= 5; i++) {
      var again = send(suggestRequest(IP_DEMO));
      assertEquals(200, again.statusCode(), "sugestão " + i + " dentro da cota: " + again.body());
    }
  }

  /**
   * O 429 do endpoint de sugestão traz {@code code: "RATE_LIMITED"} (o front decide por ele),
   * {@code Retry-After} e {@code retryAfterSeconds} — com o header {@code X-RateLimit-Remaining}
   * da última chamada aceita.
   */
  @Test
  void estouroDaCotaDeSugestaoTrazCodeRateLimitedERetryAfter() throws Exception {
    // Cota padrão: 5/min. As cinco primeiras passam (200), a sexta estoura.
    for (int attempt = 1; attempt <= 5; attempt++) {
      var accepted = send(suggestRequest(IP_ESTOURO));
      assertEquals(200, accepted.statusCode(),
              "chamada " + attempt + " deveria caber na cota: " + accepted.body());
    }

    var limited = send(suggestRequest(IP_ESTOURO));

    assertEquals(429, limited.statusCode(), limited.body());
    assertTrue(limited.headers().firstValue("Content-Type").orElse("")
                    .contains("application/problem+json"),
            "content-type do 429: " + limited.headers());
    assertTrue(limited.body().contains("\"code\":\"RATE_LIMITED\""),
            "o front precisa do code para saber que é cota: " + limited.body());
    assertTrue(limited.body().contains("\"retryAfterSeconds\""), limited.body());

    var retryAfter = limited.headers().firstValue("Retry-After");
    assertTrue(retryAfter.isPresent(), "429 precisa trazer Retry-After");
    assertTrue(Long.parseLong(retryAfter.get()) > 0, "Retry-After positivo: " + retryAfter.get());

    // O balde é por IP: outro IP não herda o estouro.
    var outroIp = send(suggestRequest("198.51.100.30"));
    assertNotEquals(429, outroIp.statusCode(),
            "IP novo não pode herdar a cota de outro: " + outroIp.body());
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private HttpRequest suggestRequest(String ip) {
    return HttpRequest.newBuilder(uri("/transactions/suggest-account"))
            .header("Content-Type", "application/json")
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .POST(HttpRequest.BodyPublishers.ofString("{\"description\":\"supermercado\"}"))
            .build();
  }

  private HttpRequest getRequest(String path, String ip) {
    return HttpRequest.newBuilder(uri(path))
            .header("Authorization", basic())
            .header("Forwarded", "for=" + ip)
            .GET()
            .build();
  }

  private HttpRequest postRequest(UUID debit, UUID credit, String key, String ip) {
    var body = """
            {"description":"Pix da demo","entries":[
              {"accountId":"%s","direction":"DEBIT","amountCents":1000},
              {"accountId":"%s","direction":"CREDIT","amountCents":1000}]}
            """.formatted(debit, credit);
    return HttpRequest.newBuilder(uri("/transactions"))
            .header("Content-Type", "application/json")
            .header("Authorization", basic())
            .header("Idempotency-Key", key)
            .header("Forwarded", "for=" + ip)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
  }

  private String basic() {
    return "Basic " + Base64.getEncoder()
            .encodeToString((USUARIO + ":" + SENHA).getBytes(StandardCharsets.UTF_8));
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
