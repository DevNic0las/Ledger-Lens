package com.github.devnic0las.ledgerlens.imports;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VisionExtractorTest {

    private final VisionExtractor extractor = new VisionExtractor(
            RestClient.builder(),
            new VisionProperties("https://example.test", "chave-teste", "modelo-teste"));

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
        assertFalse(excecao.getMessage().contains("Saida"));
        assertFalse(excecao.getMessage().contains("-5"));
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
}
