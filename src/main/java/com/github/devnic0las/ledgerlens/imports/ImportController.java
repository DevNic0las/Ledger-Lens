package com.github.devnic0las.ledgerlens.imports;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

/**
 * {@code POST /imports}: extrai as linhas de um extrato por imagem e confere os saldos.
 *
 * <p>A importação é stateless: o arquivo e as linhas existem só durante a requisição. Nada é
 * gravado em banco nem em disco. O extrator é escolhido pelo {@code contentType} do arquivo.
 */
@RestController
@RequestMapping("/imports")
class ImportController {

    static final String MENSAGEM_SALDO_NAO_CONFERE =
            "Balance does not match previous transactions";

    private final List<StatementExtractor> extractors;
    private final long maxFileBytes;
    private final ConferenciaSaldo conferencia = new ConferenciaSaldo();

    ImportController(List<StatementExtractor> extractors,
                     @Value("${spring.servlet.multipart.max-file-size:5MB}") String maxFileSize) {
        this.extractors = List.copyOf(extractors);
        this.maxFileBytes = DataSize.parse(maxFileSize).toBytes();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ImportacaoResponse> importar(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) BigDecimal saldoInicial,
            @RequestParam(required = false) BigDecimal saldoFinal) throws IOException {
        if (file.isEmpty()) {
            throw new ArquivoVazioException();
        }
        if (maxFileBytes >= 0 && file.getSize() > maxFileBytes) {
            throw new MaxUploadSizeExceededException(maxFileBytes);
        }

        String contentType = file.getContentType();
        StatementExtractor extractor = extractors.stream()
                .filter(candidate -> candidate.support(contentType))
                .findFirst()
                .orElseThrow(FormatoNaoSuportadoException::new);

        List<ExtractedLine> linhas = extractor.extract(file.getBytes(), contentType);
        List<Integer> indices = conferencia.indicesQueNaoBatem(linhas, saldoInicial, saldoFinal);
        List<ImportacaoResponse.Warning> warnings = indices.stream()
                .map(indice -> new ImportacaoResponse.Warning(indice, MENSAGEM_SALDO_NAO_CONFERE))
                .toList();
        List<ImportacaoResponse.Line> lines = linhas.stream()
                .map(ImportacaoResponse.Line::of)
                .toList();

        return ResponseEntity.ok(new ImportacaoResponse(lines, warnings));
    }
}
