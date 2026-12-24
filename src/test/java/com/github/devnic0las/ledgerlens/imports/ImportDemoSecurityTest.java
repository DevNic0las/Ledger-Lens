package com.github.devnic0las.ledgerlens.imports;

import com.github.devnic0las.ledgerlens.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Em modo demo, {@code POST /imports} é público; os demais endpoints continuam exigindo
 * credencial. O extrator é mockado: nenhum teste chama provedor externo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = {
        "lens.demo.enabled=true",
        "ledgerlens.rate-limit.enabled=false"
})
class ImportDemoSecurityTest {

    private static final String BOUNDARY = "----ledgerlens-test";

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @MockitoBean
    StatementExtractor extractor;

    @BeforeEach
    void setUp() {
        when(extractor.support(anyString())).thenReturn(true);
        when(extractor.extract(any(byte[].class), anyString())).thenReturn(List.of(
                new ExtractedLine(LocalDate.of(2026, 2, 1), "Pix",
                        new BigDecimal("10.00"), ExtractedLine.TypeMovement.ENTRY,
                        new BigDecimal("10.00"))));
    }

    @Test
    void importSemAutenticacaoEmModoDemo() throws Exception {
        var response = http.send(multipartRequest("/imports"),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(true, response.body().contains("\"lines\""));
    }

    @Test
    void outrosEndpointsContinuamExigindoAutenticacaoEmModoDemo() throws Exception {
        var response = http.send(HttpRequest.newBuilder(uri("/accounts")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(401, response.statusCode());
    }

    private HttpRequest multipartRequest(String path) {
        String body = "--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"extrato.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n"
                + "abc\r\n"
                + "--" + BOUNDARY + "--\r\n";
        return HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
