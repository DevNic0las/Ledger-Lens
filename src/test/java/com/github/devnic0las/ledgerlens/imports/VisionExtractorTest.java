package com.github.devnic0las.ledgerlens.imports;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VisionExtractorTest {

    private final VisionExtractor extractor = new VisionExtractor(
            RestClient.builder(),
            new VisionProperties("https://example.test", "chave-teste", "modelo-teste", null));

    @Test
    void parseiaListaSemCercas() {
        String content = """
                [
                  {"data":"01/02/2026","descricao":"Pix recebido","valor":100.50,"tipo":"ENTRADA","saldo":1100.50},
                  {"data":"02/02/2026","descricao":"Compra","valor":20.00,"tipo":"SAIDA","saldo":1080.50}
                ]
                """;

        List<ExtractedLine> linhas = extractor.parseContent(content);

        assertEquals(2, linhas.size());
        ExtractedLine primeira = linhas.get(0);
        assertEquals(LocalDate.of(2026, 2, 1), primeira.data());
        assertEquals("Pix recebido", primeira.description());
        assertEquals(new BigDecimal("100.50"), primeira.value());
        assertEquals(ExtractedLine.TypeMovement.ENTRY, primeira.type());
        assertEquals(new BigDecimal("1100.50"), primeira.saldo());
        ExtractedLine segunda = linhas.get(1);
        assertEquals(ExtractedLine.TypeMovement.EXIT, segunda.type());
        assertEquals(new BigDecimal("1080.50"), segunda.saldo());
    }

    @Test
    void removeCercasJson() {
        String content = """
                ```json
                [{"data":"01/02/2026","descricao":"Pix","valor":10.00,"tipo":"ENTRADA","saldo":null}]
                ```
                """;

        List<ExtractedLine> linhas = extractor.parseContent(content);

        assertEquals(1, linhas.size());
        assertNull(linhas.get(0).saldo());
    }

    @Test
    void valorInvalidoLancaExcecaoComIndice() {
        String content = """
                [
                  {"data":"01/02/2026","descricao":"Entrada","valor":10.00,"tipo":"ENTRADA","saldo":10.00},
                  {"data":"02/02/2026","descricao":"Saida","valor":-5.00,"tipo":"SAIDA","saldo":5.00}
                ]
                """;

        ExtracaoInvalidaException excecao = assertThrows(
                ExtracaoInvalidaException.class, () -> extractor.parseContent(content));

        assertEquals(1, excecao.indiceLinha());
        assertEquals("Line 1: amount must be greater than zero", excecao.getMessage());
        assertFalse(excecao.getMessage().contains("Saida"));
        assertFalse(excecao.getMessage().contains("-5"));
    }

    @Test
    void descricaoNulaLancaExcecaoComIndiceSemVazarDados() {
        String content = """
                [
                  {"data":"01/02/2026","descricao":"Entrada","valor":10.00,"tipo":"ENTRADA","saldo":10.00},
                  {"data":"02/02/2026","descricao":null,"valor":5.00,"tipo":"SAIDA","saldo":5.00}
                ]
                """;

        ExtracaoInvalidaException excecao = assertThrows(
                ExtracaoInvalidaException.class, () -> extractor.parseContent(content));

        assertEquals(1, excecao.indiceLinha());
        assertEquals("Line 1: description is empty", excecao.getMessage());
        assertFalse(excecao.getMessage().contains("5.00"));
    }

    @Test
    void dataInvalidaLancaExcecaoComIndice() {
        String content = """
                [{"data":"31/02/2026","descricao":"Pix","valor":10.00,"tipo":"ENTRADA","saldo":10.00}]
                """;

        ExtracaoInvalidaException excecao = assertThrows(
                ExtracaoInvalidaException.class, () -> extractor.parseContent(content));

        assertEquals(0, excecao.indiceLinha());
        assertEquals("Line 0: invalid date", excecao.getMessage());
        assertFalse(excecao.getMessage().contains("Pix"));
    }

    @Test
    void saldoAusenteViraNulo() {
        String content = """
                [{"data":"01/02/2026","descricao":"Pix","valor":10.00,"tipo":"ENTRADA"}]
                """;

        List<ExtractedLine> linhas = extractor.parseContent(content);

        assertEquals(1, linhas.size());
        assertNull(linhas.get(0).saldo());
    }

    @Test
    void leApenasContentIgnorandoReasoningContent() {
        String response = """
                {"choices":[{"message":{"reasoning_content":"texto que não deve ser lido","content":"[{\\"data\\":\\"01/02/2026\\",\\"descricao\\":\\"Pix\\",\\"valor\\":10.00,\\"tipo\\":\\"ENTRADA\\",\\"saldo\\":10.00}]"}}]}
                """;

        List<ExtractedLine> linhas = extractor.parseResponse(response);

        assertEquals(1, linhas.size());
        assertEquals("Pix", linhas.get(0).description());
    }

    @Test
    void endpointUsaPathConfiguradoDoProvedor() {
        assertEquals(
                "https://api-cdn.thehive.ai/api/v3/chat/completions",
                VisionExtractor.endpoint("https://api-cdn.thehive.ai", "/api/v3/chat/completions"));
    }

    @Test
    void endpointUsaChatCompletionsOpenAiPorPadrao() {
        assertEquals(
                "https://api.openai.com/v1/chat/completions",
                VisionExtractor.endpoint("https://api.openai.com", null));
        assertEquals(
                "https://api.openai.com/v1/chat/completions",
                VisionExtractor.endpoint("https://api.openai.com", ""));
    }

    @Test
    void endpointNaoDuplicaChatCompletionsQuandoBaseJaTrazOPath() {
        assertEquals(
                "https://api-cdn.thehive.ai/api/v3/chat/completions",
                VisionExtractor.endpoint(
                        "https://api-cdn.thehive.ai/api/v3/chat/completions", null));
        assertEquals(
                "https://api-cdn.thehive.ai/api/v3/chat/completions",
                VisionExtractor.endpoint(
                        "https://api-cdn.thehive.ai/api/v3/chat/completions",
                        "/api/v3/chat/completions"));
    }

    @Test
    void endpointNormalizaPathSemBarraInicial() {
        assertEquals(
                "https://api-cdn.thehive.ai/api/v3/chat/completions",
                VisionExtractor.endpoint("https://api-cdn.thehive.ai", "api/v3/chat/completions"));
    }

    @Test
    void resposta429DoProvedorViraLimiteDeUsoComRetryAfter() throws Exception {
        LimiteDeUsoException excecao = assertThrows(LimiteDeUsoException.class,
                () -> chamarProvedor(429, "42"));

        assertEquals(42, excecao.retryAfterSeconds());
    }

    @Test
    void respostaDeErroDoProvedorViraFalha() throws Exception {
        ExtracaoProvedorException excecao = assertThrows(ExtracaoProvedorException.class,
                () -> chamarProvedor(500, null));

        assertEquals(ExtracaoProvedorException.Tipo.FALHA, excecao.tipo());
    }

    private void chamarProvedor(int status, String retryAfter) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            VisionExtractor local = new VisionExtractor(
                    RestClient.builder(),
                    new VisionProperties("http://localhost:" + port, "chave-teste", "modelo-teste", null));
            local.extract(new byte[]{1, 2, 3}, "image/png");
        } finally {
            server.stop(0);
        }
    }
}
