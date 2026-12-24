package com.github.devnic0las.ledgerlens.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Autenticação na borda HTTP real: sem credencial é 401, credencial errada é 401, credencial
 * certa passa, e o health continua público.
 *
 * <p>Usa o {@link HttpClient} do JDK sem {@code Authenticator}: aqui o objetivo é controlar
 * exatamente o header {@code Authorization} de cada requisição, o que um {@code Authenticator}
 * automático esconderia.
 *
 * <p>O rate limit fica desligado neste teste (perfil {@code test}) para que ele meça só
 * autenticação — senão a contagem de requisições poderia virar 429 e mascarar um 401.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledgerlens.rate-limit.enabled=false")
class SecurityAuthenticationTest {

  private static final String USUARIO = "demo";
  private static final String SENHA = "demo";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  @Test
  void endpointProtegidoSemCredencialResponde401() throws Exception {
    var response = get("/accounts", null);

    assertEquals(401, response.statusCode());
  }

  /** Fora do modo demo, importar continua exigindo credencial. */
  @Test
  void importSemModoDemoExigeAutenticacao() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/imports"))
            .header("Content-Type", "multipart/form-data; boundary=x")
            .POST(HttpRequest.BodyPublishers.ofString("--x--\r\n"))
            .build(), HttpResponse.BodyHandlers.ofString());

    assertEquals(401, response.statusCode(), response.body());
  }

  @Test
  void credencialErradaResponde401() throws Exception {
    var response = get("/accounts", basic("demo", "senha-errada"));

    assertEquals(401, response.statusCode());
  }

  @Test
  void usuarioInexistenteResponde401() throws Exception {
    var response = get("/accounts", basic("ninguem", "demo"));

    assertEquals(401, response.statusCode());
  }

  @Test
  void credencialCertaResponde200() throws Exception {
    var response = get("/accounts", basic(USUARIO, SENHA));

    assertEquals(200, response.statusCode(), response.body());
  }

  @Test
  void healthEPublicoSemLogin() throws Exception {
    var response = get("/actuator/health", null);

    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains("UP"), response.body());
  }

  @Test
  void swaggerEPublicoSemLogin() throws Exception {
    var swaggerUi = get("/swagger-ui.html", null);

    // 302 é o redirect esperado do springdoc; o que importa é não ser 401.
    assertTrue(swaggerUi.statusCode() == 302 || swaggerUi.statusCode() == 200,
            "esperava 200/302, veio " + swaggerUi.statusCode());
  }

  /** O 401 precisa ser problem+json, não o corpo vazio padrão do Spring Security. */
  @Test
  void semCredencialRespondeProblemJson() throws Exception {
    var response = get("/accounts", null);

    assertEquals(401, response.statusCode());
    assertTrue(contentTypeIsProblemJson(response), "content-type: " + contentType(response));
    assertTrue(response.body().contains("\"title\""), response.body());
    assertTrue(response.body().contains("\"detail\""), response.body());
    // Mesmo vocabulário de code do resto da API: o front distingue 401 de 403 por code.
    assertTrue(response.body().contains("\"code\":\"UNAUTHORIZED\""), response.body());
    // Sem WWW-Authenticate de propósito: com ele, o Chrome intercepta o fetch e o app nunca
    // recebe o 401 (login e sessão expirada ficam inutilizáveis no navegador).
    assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty(),
            "o 401 não deve trazer WWW-Authenticate");
  }

  @Test
  void credencialErradaRespondeProblemJson() throws Exception {
    var response = get("/accounts", basic("demo", "errada"));

    assertEquals(401, response.statusCode());
    assertTrue(contentTypeIsProblemJson(response), "content-type: " + contentType(response));
  }

  /** Preflight CORS não pode exigir login: o navegador não manda Authorization no OPTIONS. */
  @Test
  void preflightCorsNaoExigeAutenticacao() throws Exception {
    var response = http.send(HttpRequest.newBuilder(uri("/accounts"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", "http://localhost:5173")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", "Authorization")
            .build(), HttpResponse.BodyHandlers.ofString());

    assertTrue(response.statusCode() < 400,
            "preflight não pode ser bloqueado por auth, veio " + response.statusCode());
    var allowHeaders = response.headers().firstValue("Access-Control-Allow-Headers").orElse("");
    assertTrue(allowHeaders.toLowerCase().contains("authorization"),
            "Access-Control-Allow-Headers deveria conter Authorization: " + allowHeaders);
  }

  private String basic(String usuario, String senha) {
    return "Basic " + Base64.getEncoder()
            .encodeToString((usuario + ":" + senha).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private HttpResponse<String> get(String path, String authorization) throws Exception {
    var builder = HttpRequest.newBuilder(uri(path)).GET();
    if (authorization != null) {
      builder.header("Authorization", authorization);
    }
    return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private static String contentType(HttpResponse<String> response) {
    return response.headers().firstValue("content-type").orElse("");
  }

  private static boolean contentTypeIsProblemJson(HttpResponse<String> response) {
    return contentType(response).contains("application/problem+json");
  }
}
