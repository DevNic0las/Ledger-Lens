package com.github.devnic0las.ledgerlens.imports;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP de {@code POST /imports}. O extrator é mockado: o parse e a conferência de saldo
 * têm testes próprios; aqui se mede status, corpo e cabeçalhos da borda.
 */
@WebMvcTest(ImportController.class)
@TestPropertySource(properties = "spring.servlet.multipart.max-file-size=10B")
class ImportControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    StatementExtractor extractor;

    @Test
    void importaEFormataRespostaComAvisos() throws Exception {
        when(extractor.support("image/png")).thenReturn(true);
        when(extractor.extract(any(byte[].class), eq("image/png"))).thenReturn(List.of(
                new ExtractedLine(LocalDate.of(2026, 2, 1), "Pix recebido",
                        new BigDecimal("100.50"), ExtractedLine.TypeMovement.ENTRY,
                        new BigDecimal("1100.50")),
                new ExtractedLine(LocalDate.of(2026, 2, 2), "Compra",
                        new BigDecimal("50.00"), ExtractedLine.TypeMovement.EXIT,
                        new BigDecimal("1080.00"))));

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.png", "image/png",
                                new byte[]{1, 2, 3}))
                        .param("saldoInicial", "1000.00"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].date").value("2026-02-01"))
                .andExpect(jsonPath("$.lines[0].description").value("Pix recebido"))
                .andExpect(jsonPath("$.lines[0].amount").value(100.50))
                .andExpect(jsonPath("$.lines[0].type").value("INCOME"))
                .andExpect(jsonPath("$.lines[0].balance").value(1100.50))
                .andExpect(jsonPath("$.lines[0].descricao").doesNotExist())
                .andExpect(jsonPath("$.lines[0].valor").doesNotExist())
                .andExpect(jsonPath("$.lines[1].type").value("EXPENSE"))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0].index").value(1))
                .andExpect(jsonPath("$.warnings[0].message")
                        .value("Balance does not match previous transactions"));
    }

    @Test
    void arquivoVazioResponde400ComCorpoDeErroProprio() throws Exception {
        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "vazio.png", "image/png", new byte[0])))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Empty file"))
                .andExpect(jsonPath("$.code").value("ARQUIVO_VAZIO"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.codigo").doesNotExist())
                .andExpect(jsonPath("$.mensagem").doesNotExist());

        verifyNoInteractions(extractor);
    }

    @Test
    void arquivoAcimaDoLimiteResponde413() throws Exception {
        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "grande.png", "image/png",
                                new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11})))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(413))
                .andExpect(jsonPath("$.title").value("File too large"))
                .andExpect(jsonPath("$.code").value("ARQUIVO_MUITO_GRANDE"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        verifyNoInteractions(extractor);
    }

    @Test
    void contentTypeNaoSuportadoResponde415() throws Exception {
        when(extractor.support("text/plain")).thenReturn(false);

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.txt", "text/plain",
                                new byte[]{1, 2, 3})))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.title").value("Unsupported file type"))
                .andExpect(jsonPath("$.code").value("FORMATO_NAO_SUPORTADO"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void extracaoInvalidaResponde422() throws Exception {
        when(extractor.support("image/png")).thenReturn(true);
        when(extractor.extract(any(byte[].class), eq("image/png")))
                .thenThrow(new ExtracaoInvalidaException(1, "invalid amount"));

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.png", "image/png",
                                new byte[]{1, 2, 3})))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.title").value("Invalid extraction"))
                .andExpect(jsonPath("$.code").value("EXTRACAO_INVALIDA"))
                .andExpect(jsonPath("$.message").value("Line 1: invalid amount"));
    }

    @Test
    void limiteDeUsoDoProvedorResponde429ComRetryAfter() throws Exception {
        when(extractor.support("image/png")).thenReturn(true);
        when(extractor.extract(any(byte[].class), eq("image/png")))
                .thenThrow(new LimiteDeUsoException(30));

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.png", "image/png",
                                new byte[]{1, 2, 3})))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.code").value("LIMITE_DE_USO"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.retryAfterSeconds").value(30));
    }

    @Test
    void timeoutDoModeloResponde504() throws Exception {
        when(extractor.support("image/png")).thenReturn(true);
        when(extractor.extract(any(byte[].class), eq("image/png")))
                .thenThrow(new ExtracaoProvedorException(
                        ExtracaoProvedorException.Tipo.TIMEOUT, "tempo esgotado", null));

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.png", "image/png",
                                new byte[]{1, 2, 3})))
                .andExpect(status().isGatewayTimeout())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(504))
                .andExpect(jsonPath("$.title").value("Provider timeout"))
                .andExpect(jsonPath("$.code").value("TEMPO_LIMITE_EXCEDIDO"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void erroDoProvedorResponde502() throws Exception {
        when(extractor.support("image/png")).thenReturn(true);
        when(extractor.extract(any(byte[].class), eq("image/png")))
                .thenThrow(new ExtracaoProvedorException(
                        ExtracaoProvedorException.Tipo.FALHA, "HTTP 500", null));

        mvc.perform(multipart("/imports")
                        .file(new MockMultipartFile("file", "extrato.png", "image/png",
                                new byte[]{1, 2, 3})))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.title").value("Provider unavailable"))
                .andExpect(jsonPath("$.code").value("PROVEDOR_INDISPONIVEL"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }
}
