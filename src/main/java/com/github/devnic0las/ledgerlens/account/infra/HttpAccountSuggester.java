package com.github.devnic0las.ledgerlens.account.infra;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Adaptador real: pergunta a um modelo remoto qual conta combina com a descrição.
 *
 * <p>Substitui o {@link KeywordAccountSuggester} <b>sem mudar a porta</b>: mesma assinatura,
 * mesmo {@link Suggestion}, mesma tradução de falha em {@link SuggestionProviderException}.
 * A camada de aplicação continua sendo quem valida o id devolvido e aplica o limiar — este
 * adaptador não repete essas regras, ele só conversa com o provedor.
 *
 * <p><b>Protocolo.</b> Fala o dialeto <i>chat completions</i> compatível com OpenAI, que é o que
 * a maioria dos provedores expõe; a base URL vem de configuração, então trocar de fornecedor é
 * trocar uma URL, não a classe. A resposta do modelo é JSON dentro do campo {@code content},
 * e é ele que vira {@link Suggestion}.
 *
 * <p><b>Nunca escreve no ledger.</b> O método é uma chamada HTTP de leitura: nenhuma conta,
 * transação ou lançamento é criado por aqui. O {@code @Transactional(readOnly = true)} do caso
 * de uso segue sendo a declaração; este adaptador não tem {@code AccountRepository}.
 *
 * <p><b>Falha vira exceção, nunca sugestão vazia.</b> Status de erro, corpo inválido, confiança
 * fora de {@code [0,1]}, tempo esgotado e host inalcançável viram
 * {@link SuggestionProviderException}. Devolver {@code empty()} nesses casos confundiria "não
 * sei dizer" com "o provedor caiu" e transformaria indisponibilidade em 200 vazio.
 *
 * <p><b>O prompt carrega todas as contas recebidas.</b> O adaptador não pagina nem filtra: a
 * lista de candidatas é decisão da aplicação. Enquanto ela entregar a tabela inteira, o custo
 * do prompt cresce com o número de contas — é a dívida registrada em {@code docs/STATUS.md} e
 * o motivo de este adaptador não ser ativado por padrão.
 */
public class HttpAccountSuggester implements AccountSuggester {

  /**
   * Instrução fixa. Ela pede JSON estrito e id existente porque o formato é o contrato: o
   * campo precisa casar com o que {@link #parse} lê, e o modelo não pode ser convidado a
   * inventar um id — se inventar, a aplicação descarta, mas é melhor não pedir.
   */
  private static final String SYSTEM_PROMPT = """
          Você escolhe a conta contábil mais provável para uma descrição de transação.
          Responda APENAS com um objeto JSON, sem texto ao redor, no formato exato:
          {"accountId": "<uuid da lista ou null>", "confidence": <número entre 0 e 1>}
          Use somente um accountId presente na lista de contas fornecida.
          Se nenhuma conta servir, use null e confidence 0.0.
          """;

  private final HttpClient httpClient;
  private final ObjectMapper objectMapper;
  private final URI endpoint;
  private final String apiKey;
  private final String model;
  private final Duration timeout;

  /** Caminho de chat do dialeto OpenAI, usado quando nenhum outro é configurado. */
  public static final String DEFAULT_PATH = "/v1/chat/completions";

  /**
   * @param baseUrl raiz do provedor; a barra final é removida
   * @param timeout tempo máximo da chamada inteira — esgotá-lo é falha do provedor, não do
   *                domínio, por isso termina em {@link SuggestionProviderException}
   */
  public HttpAccountSuggester(String baseUrl, String apiKey, String model, Duration timeout) {
    this(baseUrl, apiKey, model, timeout, DEFAULT_PATH);
  }

  /**
   * @param path caminho do endpoint de chat, a partir da raiz da base URL. Existe porque nem
   *             todo provedor serve chat em {@code /v1/chat/completions}: a Hive serve em
   *             {@code /api/v3/chat/completions}. Fixar o caminho fazia a URL final sair com o
   *             prefixo duplicado e o provedor responder 404.
   */
  public HttpAccountSuggester(String baseUrl, String apiKey, String model, Duration timeout,
                              String path) {
    this(HttpClient.newBuilder().connectTimeout(timeout).build(),
            new ObjectMapper(), baseUrl, apiKey, model, timeout, path);
  }

  HttpAccountSuggester(HttpClient httpClient, ObjectMapper objectMapper, String baseUrl,
                       String apiKey, String model, Duration timeout, String path) {
    this.httpClient = httpClient;
    this.objectMapper = objectMapper;
    this.endpoint = URI.create(stripTrailingSlash(baseUrl) + normalisePath(path));
    this.apiKey = apiKey;
    this.model = model;
    this.timeout = timeout;
  }

  @Override
  public Suggestion suggest(String description, List<Account> accounts) {
    // Sem candidatos não há pergunta: chamar um modelo pago para receber "null" seria gasto
    // puro. A porta já prevê lista vazia, então responder localmente é o comportamento certo.
    if (accounts.isEmpty()) {
      return Suggestion.empty();
    }

    HttpResponse<String> response = send(description, accounts);

    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new SuggestionProviderException(
              "Suggestion provider returned HTTP " + response.statusCode(), null);
    }

    return parse(response.body());
  }

  private HttpResponse<String> send(String description, List<Account> accounts) {
    HttpRequest request = HttpRequest.newBuilder(endpoint)
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(requestBody(description, accounts)))
            .build();
    try {
      return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException exception) {
      throw new SuggestionProviderException("Account suggestion provider is unreachable", exception);
    } catch (InterruptedException interrupted) {
      // Preservar o flag de interrupção: engoli-lo faria o thread seguir como se nada tivesse
      // acontecido, e quem cancelou perderia o sinal.
      Thread.currentThread().interrupt();
      throw new SuggestionProviderException("Account suggestion call was interrupted", interrupted);
    }
  }

  private String requestBody(String description, List<Account> accounts) {
    try {
      var root = objectMapper.createObjectNode();
      root.put("model", model);
      root.put("temperature", 0.0);
      var messages = root.putArray("messages");
      messages.addObject().put("role", "system").put("content", SYSTEM_PROMPT);
      messages.addObject().put("role", "user").put("content", userPrompt(description, accounts));
      return objectMapper.writeValueAsString(root);
    } catch (JacksonException exception) {
      throw new SuggestionProviderException("Could not serialize the suggestion request", exception);
    }
  }

  /**
   * Lista as contas em uma linha por conta. O id vai junto porque é ele que o modelo precisa
   * devolver; sem ele a resposta teria que ser traduzida por nome, e nome não é único.
   */
  private static String userPrompt(String description, List<Account> accounts) {
    String candidates = accounts.stream()
            .map(account -> "- " + account.id() + " | " + account.name() + " | " + account.type())
            .collect(Collectors.joining("\n"));
    return "Descrição da transação: " + description + "\n\nContas disponíveis:\n" + candidates;
  }

  /**
   * Lê o conteúdo do modelo. Duas camadas de JSON: o envelope do provedor e o JSON que o
   * modelo escreveu dentro de {@code content}. Qualquer desvio — envelope inesperado, conteúdo
   * não-JSON, confiança de tipo errado ou fora da faixa — é falha do provedor, não do domínio.
   *
   * <p><b>Por que validar o tipo em vez de converter.</b> {@code asDouble()} é coercivo:
   * {@code true} vira {@code 1.0} e {@code "alta"} vira {@code 0.0}. As duas conversões são
   * piores que uma exceção — a primeira daria ao palpite mais vago a confiança máxima e
   * faria o id passar o limiar de {@code 0.5}; a segunda transformaria provedor fora do
   * contrato em "não reconheci nada", indistinguível de uma resposta legítima. Campo ausente
   * tem o mesmo defeito: {@code path()} devolve {@code MISSING} e a confiança sai {@code 0.0}
   * sem ninguém notar que o provedor esqueceu de responder. Por isso cada campo é checado
   * pelo tipo antes de virar valor, e o {@code null} explícito — que o prompt pede quando nada
   * serve — continua sendo aceito.
   */
  private Suggestion parse(String responseBody) {
    try {
      JsonNode envelope = objectMapper.readTree(responseBody);
      JsonNode content = envelope.path("choices").path(0).path("message").path("content");
      if (!content.isTextual()) {
        throw new SuggestionProviderException(
                "Suggestion provider answer has no message content", null);
      }

      JsonNode answer = objectMapper.readTree(content.asText());

      JsonNode accountIdNode = answer.path("accountId");
      UUID accountId;
      if (accountIdNode.isMissingNode() || accountIdNode.isNull()) {
        accountId = null;
      } else if (accountIdNode.isTextual()) {
        accountId = UUID.fromString(accountIdNode.asText());
      } else {
        throw new SuggestionProviderException(
                "Suggestion provider returned an accountId that is not a string", null);
      }

      JsonNode confidenceNode = answer.path("confidence");
      double confidence;
      if (confidenceNode.isMissingNode()) {
        throw new SuggestionProviderException(
                "Suggestion provider answer has no confidence field", null);
      } else if (confidenceNode.isNull()) {
        // "Não sei" explícito, como o prompt pede quando nenhuma conta serve.
        confidence = 0.0;
      } else if (confidenceNode.isNumber()) {
        confidence = confidenceNode.asDouble();
      } else {
        throw new SuggestionProviderException(
                "Suggestion provider returned a confidence that is not a number", null);
      }

      return new Suggestion(accountId, confidence);
    } catch (SuggestionProviderException exception) {
      throw exception;
    } catch (JacksonException | IllegalArgumentException exception) {
      // IllegalArgumentException cobre UUID malformado e confiança fora de [0,1] recusada pelo
      // construtor de Suggestion: nos dois casos quem produziu o valor errado foi o provedor.
      throw new SuggestionProviderException("Suggestion provider returned an unusable answer", exception);
    }
  }

  private static String stripTrailingSlash(String baseUrl) {
    return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
  }

  /**
   * Garante exatamente uma barra entre a base e o caminho. Sem isso, {@code "api/v3/..."} sem
   * barra inicial viraria {@code hostapi/v3/...}, e a configuração pareceria certa.
   */
  private static String normalisePath(String path) {
    if (path == null || path.isBlank()) {
      return DEFAULT_PATH;
    }
    return path.startsWith("/") ? path : "/" + path;
  }
}
