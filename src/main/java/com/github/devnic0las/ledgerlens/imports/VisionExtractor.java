package com.github.devnic0las.ledgerlens.imports;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class VisionExtractor implements StatementExtractor {

    private static final Logger log = LoggerFactory.getLogger(VisionExtractor.class);

    private static final Set<String> TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    private static final String CHAT_COMPLETIONS_PATH = "/v1/chat/completions";

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);

    private static final Pattern CODE_FENCE =
            Pattern.compile("^```(?:json)?\\s*(.*?)\\s*```$", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    static final String PROMPT = "Leia esta imagem de extrato bancário. Devolva SOMENTE um JSON com uma lista de objetos com os campos: data (dd/MM/yyyy), descricao, valor (número positivo, ponto como decimal), tipo (ENTRADA ou SAIDA), saldo (saldo da conta após a linha, número com ponto decimal, ou null se o print não mostrar). Se algum campo não estiver legível, use null. Não invente linhas nem valores. Não escreva nada fora do JSON.";

    private final ObjectMapper objectMapper = JsonMapper.builder()
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();
    private final RestClient client;
    private final String endpoint;
    private final String model;

    public VisionExtractor(RestClient.Builder builder, VisionProperties props) {
        this.model = props.model();
        this.endpoint = endpoint(props.url(), props.path());
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(60));
        this.client = builder
                .defaultHeader("Authorization", "Bearer " + props.apiKey())
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public boolean support(String contentType) {
        return contentType != null && TYPES.contains(contentType.toLowerCase(Locale.ROOT));
    }

    @Override
    public List<ExtractedLine> extract(byte[] file, String contentType) {
        String base64 = Base64.getEncoder().encodeToString(file);
        String dataUrl = "data:" + contentType + ";base64," + base64;

        Map<String, Object> imageUrl = Map.of("url", dataUrl);
        List<Map<String, Object>> content = List.of(
                Map.of("type", "text", "text", PROMPT),
                Map.of("type", "image_url", "image_url", imageUrl));
        Map<String, Object> message = Map.of("role", "user", "content", content);
        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0,
                "messages", List.of(message));

        String response;
        try {
            response = client.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException exception) {
            throw translateHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw translateResourceFailure(exception);
        } catch (RestClientException exception) {
            throw new ExtracaoProvedorException(
                    ExtracaoProvedorException.Tipo.FALHA, "Failed to call vision provider", exception);
        }

        if (response == null) {
            throw new ExtracaoProvedorException(
                    ExtracaoProvedorException.Tipo.FALHA, "Vision provider returned an empty body", null);
        }
        return parseResponse(response);
    }

    private static RuntimeException translateHttpFailure(RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        if (status == 429) {
            return new LimiteDeUsoException(retryAfterSeconds(exception));
        }
        return new ExtracaoProvedorException(
                ExtracaoProvedorException.Tipo.FALHA,
                "Vision provider returned HTTP " + status,
                exception);
    }

    private static long retryAfterSeconds(RestClientResponseException exception) {
        HttpHeaders headers = exception.getResponseHeaders();
        String header = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (header != null && !header.isBlank()) {
            try {
                long seconds = Long.parseLong(header.trim());
                if (seconds > 0) {
                    return seconds;
                }
            } catch (NumberFormatException ignored) {
                // Header em formato de data HTTP ou inválido: cai no padrão.
            }
        }
        return 60;
    }

    private static RuntimeException translateResourceFailure(ResourceAccessException exception) {
        if (isTimeout(exception)) {
            return new ExtracaoProvedorException(
                    ExtracaoProvedorException.Tipo.TIMEOUT, "Vision provider timed out", exception);
        }
        return new ExtracaoProvedorException(
                ExtracaoProvedorException.Tipo.FALHA, "Vision provider is unreachable", exception);
    }

    private static boolean isTimeout(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    List<ExtractedLine> parseResponse(String responseBody) {
        JsonNode content;
        try {
            JsonNode envelope = objectMapper.readTree(responseBody);
            content = envelope.path("choices").path(0).path("message").path("content");
        } catch (JacksonException exception) {
            throw new ExtracaoInvalidaException("Model response is not valid JSON");
        }
        if (!content.isTextual()) {
            throw new ExtracaoInvalidaException("Model response has no choices[0].message.content");
        }

        String rawContent = content.asText();
        log.debug("Conteúdo cru do modelo de visão: {}", rawContent);
        return parseContent(rawContent);
    }

    List<ExtractedLine> parseContent(String content) {
        JsonNode root;
        try {
            root = objectMapper.readTree(stripCodeFence(content));
        } catch (JacksonException exception) {
            throw new ExtracaoInvalidaException("Model content is not valid JSON");
        }
        if (root == null || !root.isArray()) {
            throw new ExtracaoInvalidaException("Model content must be a JSON list");
        }

        List<ExtractedLine> lines = new ArrayList<>();
        for (int i = 0; i < root.size(); i++) {
            lines.add(parseLine(root.get(i), i));
        }
        return List.copyOf(lines);
    }

    private static ExtractedLine parseLine(JsonNode node, int index) {
        if (node == null || !node.isObject()) {
            throw new ExtracaoInvalidaException(index, "line is not a JSON object");
        }

        LocalDate data = parseDate(node.path("data"), index);
        String descricao = parseDescription(node.path("descricao"), index);
        BigDecimal valor = parsePositiveAmount(node.path("valor"), index);
        ExtractedLine.TypeMovement tipo = parseType(node.path("tipo"), index);
        BigDecimal saldo = parseOptionalBalance(node.path("saldo"), index);
        return new ExtractedLine(data, descricao, valor, tipo, saldo);
    }

    private static LocalDate parseDate(JsonNode node, int index) {
        if (!node.isTextual()) {
            throw new ExtracaoInvalidaException(index, "invalid date");
        }
        try {
            return LocalDate.parse(node.asText(), DATE_FORMAT);
        } catch (DateTimeParseException exception) {
            throw new ExtracaoInvalidaException(index, "invalid date");
        }
    }

    private static String parseDescription(JsonNode node, int index) {
        if (!node.isTextual() || node.asText().isBlank()) {
            throw new ExtracaoInvalidaException(index, "description is empty");
        }
        return node.asText();
    }

    private static BigDecimal parsePositiveAmount(JsonNode node, int index) {
        if (!node.isNumber()) {
            throw new ExtracaoInvalidaException(index, "invalid amount");
        }
        BigDecimal value = node.decimalValue();
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ExtracaoInvalidaException(index, "amount must be greater than zero");
        }
        return value;
    }

    private static ExtractedLine.TypeMovement parseType(JsonNode node, int index) {
        if (!node.isTextual()) {
            throw new ExtracaoInvalidaException(index, "invalid type");
        }
        return switch (node.asText()) {
            case "ENTRADA" -> ExtractedLine.TypeMovement.ENTRY;
            case "SAIDA" -> ExtractedLine.TypeMovement.EXIT;
            default -> throw new ExtracaoInvalidaException(index, "invalid type");
        };
    }

    private static BigDecimal parseOptionalBalance(JsonNode node, int index) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isNumber()) {
            throw new ExtracaoInvalidaException(index, "invalid balance");
        }
        return node.decimalValue();
    }

    private static String stripCodeFence(String content) {
        String trimmed = content.trim();
        Matcher matcher = CODE_FENCE.matcher(trimmed);
        return matcher.matches() ? matcher.group(1).trim() : trimmed;
    }

    /**
     * Monta a URL do chat. Usa o mesmo {@code LEDGERLENS_SUGGESTER_PATH} da sugestão de
     * conta: provedores como a Hive servem em {@code /api/v3/chat/completions}, não no
     * padrão {@code /v1/chat/completions}. Base que já termina no path de chat não é
     * duplicada.
     */
    static String endpoint(String url, String path) {
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        String normalizedPath = path == null || path.isBlank() ? CHAT_COMPLETIONS_PATH : path;
        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }
        return base.endsWith(normalizedPath) ? base : base + normalizedPath;
    }
}
