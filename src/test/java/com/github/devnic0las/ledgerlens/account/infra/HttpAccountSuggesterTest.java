package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * O adaptador HTTP só pode devolver {@link Suggestion} ou lançar
 * {@link SuggestionProviderException}. Ver "ou lançar" é o ponto da classe: um modelo remoto
 * indisponível não pode virar "nenhuma conta" silenciosa, porque 200 vazio esconde
 * indisponibilidade atrás de uma resposta de sucesso.
 */
class HttpAccountSuggesterTest {

  private static final UUID MERCADO_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID PADARIA_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

  private HttpServer server;
  private final AtomicReference<String> receivedBody = new AtomicReference<>();
  private final AtomicReference<String> receivedPath = new AtomicReference<>();
  private final AtomicReference<String> receivedAuthorization = new AtomicReference<>();
  private volatile int status = 200;
  private volatile String responseBody = "{}";
  private volatile long delayMillis = 0;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    // Contexto na raiz e não no path fixo: assim o teste de path configurável consegue
    // observar qual caminho a aplicação montou. Com um contexto por path, um path diferente
    // devolveria 404 do próprio servidor de teste e mascararia o que se quer provar.
    server.createContext("/", exchange -> {
      receivedPath.set(exchange.getRequestURI().getPath());
      receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      receivedAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
      if (delayMillis > 0) {
        try {
          Thread.sleep(delayMillis);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      }
      byte[] payload = responseBody.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, payload.length);
      exchange.getResponseBody().write(payload);
      exchange.close();
    });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void turnsTheModelAnswerIntoASuggestion() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":\\\"" + MERCADO_ID
            + "\\\",\\\"confidence\\\":0.9}\"}}]}");

    Suggestion suggestion = suggester().suggest("Compra no mercado", accounts());

    assertEquals(MERCADO_ID, suggestion.accountId());
    assertEquals(0.9, suggestion.confidence());
  }

  /**
   * Modelo que responde "não sei" é resposta legítima, não falha: a porta já prevê sugestão
   * vazia, e transformar isso em 502 confundiria ausência de palpite com provedor caído.
   */
  @Test
  void treatsNoAnswerAsEmptySuggestion() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");

    Suggestion suggestion = suggester().suggest("Compra no mercado", accounts());

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  /** O adaptador não valida id: quem decide se o id existe é a camada de aplicação. */
  @Test
  void passesThroughAnIdItDoesNotRecognize() {
    UUID invented = UUID.fromString("33333333-3333-3333-3333-333333333333");
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":\\\"" + invented
            + "\\\",\\\"confidence\\\":0.8}\"}}]}");

    assertEquals(invented, suggester().suggest("Compra no mercado", accounts()).accountId());
  }

  @Test
  void sendsTheAuthorizationHeaderAndTheCandidateAccounts() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");

    suggester().suggest("Compra no mercado", accounts());

    assertEquals("Bearer test-key", receivedAuthorization.get());
    String body = receivedBody.get();
    assertTrue(body.contains(MERCADO_ID.toString()), "prompt deve conter o id da conta");
    assertTrue(body.contains("Mercado"), "prompt deve conter o nome da conta");
    assertTrue(body.contains("Compra no mercado"), "prompt deve conter a descrição");
  }

  @Test
  void doesNotCallTheModelWhenThereAreNoAccounts() {
    respondWith("{\"choices\":[]}");

    Suggestion suggestion = suggester().suggest("Compra no mercado", List.of());

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
    assertNull(receivedBody.get(), "sem candidatos não deve haver chamada de rede");
  }

  @Test
  void providerErrorStatusBecomesProviderException() {
    status = 401;
    respondWith("{\"error\":{\"message\":\"invalid api key\"}}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /**
   * A faixa de sucesso é {@code 200..299}. Um {@code 300} exato não é sucesso: é redirecionamento,
   * e o corpo de um 3xx não é a resposta do modelo. Com a fronteira errada ({@code status > 300}),
   * o adaptador tentaria fazer parse dele e devolveria uma sugestão vazia em vez de 502.
   */
  @Test
  void redirectStatusBecomesProviderException() {
    status = 300;
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  @Test
  void malformedJsonPayloadBecomesProviderException() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"not json at all\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /** Confiança fora de [0,1] é recusada no value object; o adaptador não pode vazar isso cru. */
  @Test
  void outOfRangeConfidenceBecomesProviderException() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":1.5}\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /**
   * {@code true} não é confiança. O {@code asDouble()} do Jackson 2 converte booleano para
   * {@code 1.0}, o que daria ao palpite mais vago a confiança máxima e faria o id passar o
   * limiar de {@code 0.5}. Um campo com o tipo errado é o provedor quebrando o contrato.
   */
  @Test
  void booleanConfidenceBecomesProviderException() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":\\\"" + MERCADO_ID
            + "\\\",\\\"confidence\\\":true}\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /** Texto que não é número idem: `asDouble` devolvia 0.0 e a falha passava por "não sei". */
  @Test
  void nonNumericConfidenceBecomesProviderException() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":\\\"" + MERCADO_ID
            + "\\\",\\\"confidence\\\":\\\"alta\\\"}\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /**
   * Campo ausente é resposta incompleta, não confiança zero: o provedor que esquece o campo
   * está quebrado, e tratá-lo como "não sei" esconderia isso atrás de um 200.
   */
  @Test
  void missingConfidenceBecomesProviderException() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":\\\"" + MERCADO_ID
            + "\\\"}\"}}]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /** {@code null} explícito é o "não sei" que o prompt pede quando nada serve. */
  @Test
  void nullConfidenceIsAcceptedAsZero() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":null}\"}}]}");

    Suggestion suggestion = suggester().suggest("Compra no mercado", accounts());

    assertNull(suggestion.accountId());
    assertEquals(0.0, suggestion.confidence());
  }

  @Test
  void timeoutBecomesProviderException() {
    delayMillis = 3_000;
    respondWith("{\"choices\":[]}");

    assertThrows(SuggestionProviderException.class,
            () -> suggester().suggest("Compra no mercado", accounts()));
  }

  /**
   * Base URL com barra final é o que qualquer pessoa cola de um painel de provedor. Sem remover a
   * barra, o endpoint vira {@code //v1/chat/completions} e o servidor responde 404, ou passa por
   * um caminho diferente. O {@code stripTrailingSlash} corta exatamente um caractere; com +1 no
   * lugar de -1, o último caractere da URL original sobreviveria e o caminho ficaria errado.
   */
  @Test
  void trailingSlashInBaseUrlIsRemoved() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");
    var withSlash = new HttpAccountSuggester(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/",
            "test-key", "gpt-test-model", Duration.ofMillis(1_000));

    var suggestion = withSlash.suggest("Compra no mercado", accounts());

    assertEquals(0.0, suggestion.confidence(), "a chamada tem que chegar no endpoint correto");
    assertEquals("/v1/chat/completions", receivedPath.get(),
            "o default continua sendo o dialeto OpenAI");
  }

  /**
   * O caminho do endpoint é configuração, não constante. A Hive expõe chat em
   * {@code /api/v3/chat/completions}, e fixar {@code /v1/chat/completions} no código fazia a
   * URL final virar {@code /api/v3/v1/chat/completions} e voltar 404. Todos os testes acima
   * usam o default, para continuar provando o dialeto OpenAI.
   */
  @Test
  void endpointPathIsConfigurable() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");
    var custom = new HttpAccountSuggester(
            "http://127.0.0.1:" + server.getAddress().getPort(),
            "test-key", "gpt-test-model", Duration.ofMillis(1_000),
            "/api/v3/chat/completions");

    custom.suggest("Compra no mercado", accounts());

    assertEquals("/api/v3/chat/completions", receivedPath.get(),
            "o path configurado tem que ser usado sem prefixo duplicado");
  }

  /**
   * Path informado sem barra inicial tem que funcionar: é como a maioria das pessoas escreve
   * uma propriedade de configuração. Sem normalizar, a URL viraria {@code hostapi/v3/...}.
   */
  @Test
  void endpointPathWithoutLeadingSlashIsNormalized() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");
    var custom = new HttpAccountSuggester(
            "http://127.0.0.1:" + server.getAddress().getPort(),
            "test-key", "gpt-test-model", Duration.ofMillis(1_000),
            "api/v3/chat/completions");

    var suggestion = custom.suggest("Compra no mercado", accounts());

    assertEquals(0.0, suggestion.confidence());
    assertEquals("/api/v3/chat/completions", receivedPath.get(),
            "path sem barra inicial não pode colar na base");
  }

  /** Base URL com barra final e path customizado não podem duplicar a barra. */
  @Test
  void baseUrlWithTrailingSlashAndCustomPathStillBuildsOneSlash() {
    respondWith("{\"choices\":[{\"message\":{\"content\":\"{\\\"accountId\\\":null,"
            + "\\\"confidence\\\":0.0}\"}}]}");
    var custom = new HttpAccountSuggester(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/",
            "test-key", "gpt-test-model", Duration.ofMillis(1_000),
            "/api/v3/chat/completions");

    custom.suggest("Compra no mercado", accounts());

    assertEquals("/api/v3/chat/completions", receivedPath.get(),
            "barra final da base e barra inicial do path não podem virar duas");
  }

  @Test
  void unreachableHostBecomesProviderException() {
    HttpAccountSuggester unreachable = new HttpAccountSuggester(
            "http://127.0.0.1:1", "test-key", "gpt-test-model", Duration.ofMillis(500));

    assertThrows(SuggestionProviderException.class,
            () -> unreachable.suggest("Compra no mercado", accounts()));
  }

  private void respondWith(String body) {
    this.responseBody = body;
  }

  private HttpAccountSuggester suggester() {
    return new HttpAccountSuggester(
            "http://127.0.0.1:" + server.getAddress().getPort(),
            "test-key",
            "gpt-test-model",
            Duration.ofMillis(1_000));
  }

  private static List<Account> accounts() {
    return List.of(
            account("Mercado", AccountType.EXPENSE, MERCADO_ID),
            account("Padaria", AccountType.EXPENSE, PADARIA_ID));
  }

  private static Account account(String name, AccountType type, UUID id) {
    return new Account(id, name, "BRL", type);
  }
}
