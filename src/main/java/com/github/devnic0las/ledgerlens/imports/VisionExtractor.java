package com.github.devnic0las.ledgerlens.imports;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.http.HttpClient;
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
        this.endpoint = endpoint(props.url());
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

        String response = client.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        return parseResponse(response);
    }

    List<ExtractedLine> parseResponse(String responseBody) {
        JsonNode content;
        try {
            JsonNode envelope = objectMapper.readTree(responseBody);
            content = envelope.path("choices").path(0).path("message").path("content");
        } catch (JacksonException exception) {
            throw new ExtracaoInvalidaException("Resposta do modelo não é um JSON válido");
        }
        if (!content.isTextual()) {
            throw new ExtracaoInvalidaException("Resposta do modelo sem choices[0].message.content");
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
            throw new ExtracaoInvalidaException("Conteúdo do modelo não é um JSON válido");
        }
        if (root == null || !root.isArray()) {
            throw new ExtracaoInvalidaException("Conteúdo do modelo deveria ser uma lista JSON");
        }

        List<ExtractedLine> lines = new ArrayList<>();
        for (int i = 0; i < root.size(); i++) {
            lines.add(parseLine(root.get(i), i));
        }
        return List.copyOf(lines);
    }

    private static ExtractedLine parseLine(JsonNode node, int index) {
        if (node == null || !node.isObject()) {
            throw new ExtracaoInvalidaException(index, "linha não é um objeto JSON");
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
            throw new ExtracaoInvalidaException(index, "data inválida");
        }
        try {
            return LocalDate.parse(node.asText(), DATE_FORMAT);
        } catch (DateTimeParseException exception) {
            throw new ExtracaoInvalidaException(index, "data inválida");
        }
    }

    private static String parseDescription(JsonNode node, int index) {
        if (!node.isTextual() || node.asText().isBlank()) {
            throw new ExtracaoInvalidaException(index, "descrição vazia");
        }
        return node.asText();
    }

    private static BigDecimal parsePositiveAmount(JsonNode node, int index) {
        if (!node.isNumber()) {
            throw new ExtracaoInvalidaException(index, "valor inválido");
        }
        BigDecimal value = node.decimalValue();
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ExtracaoInvalidaException(index, "valor deve ser maior que zero");
        }
        return value;
    }

    private static ExtractedLine.TypeMovement parseType(JsonNode node, int index) {
        if (!node.isTextual()) {
            throw new ExtracaoInvalidaException(index, "tipo inválido");
        }
        return switch (node.asText()) {
            case "ENTRADA" -> ExtractedLine.TypeMovement.ENTRY;
            case "SAIDA" -> ExtractedLine.TypeMovement.EXIT;
            default -> throw new ExtracaoInvalidaException(index, "tipo inválido");
        };
    }

    private static BigDecimal parseOptionalBalance(JsonNode node, int index) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isNumber()) {
            throw new ExtracaoInvalidaException(index, "saldo inválido");
        }
        return node.decimalValue();
    }

    private static String stripCodeFence(String content) {
        String trimmed = content.trim();
        Matcher matcher = CODE_FENCE.matcher(trimmed);
        return matcher.matches() ? matcher.group(1).trim() : trimmed;
    }

    private static String endpoint(String url) {
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        return base.endsWith("/chat/completions") ? base : base + CHAT_COMPLETIONS_PATH;
    }
}
