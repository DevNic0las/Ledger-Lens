package com.github.devnic0las.ledgerlens.imports;

import com.github.devnic0las.ledgerlens.api.ApiProblems;
import com.github.devnic0las.ledgerlens.api.ErrorCode;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * Tradução de falhas da importação para o mesmo contrato de erro do resto da API:
 * {@code application/problem+json} com {@code code} e {@code message}. Mensagens de provedor e
 * causas internas nunca são copiadas para a resposta.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ImportacaoExceptionHandler {

    @ExceptionHandler(ExtracaoInvalidaException.class)
    ProblemDetail extracaoInvalida(ExtracaoInvalidaException exception) {
        return ApiProblems.of(ErrorCode.EXTRACAO_INVALIDA, "Invalid extraction", exception.getMessage());
    }

    @ExceptionHandler(LimiteDeUsoException.class)
    ResponseEntity<ProblemDetail> limiteDeUso(LimiteDeUsoException exception) {
        long retryAfterSeconds = exception.retryAfterSeconds();
        String message = "Usage limit reached. Retry after " + retryAfterSeconds + " seconds.";
        ProblemDetail problem = ApiProblems.of(ErrorCode.LIMITE_DE_USO, "Too Many Requests", message);
        problem.setProperty("retryAfterSeconds", retryAfterSeconds);
        return ResponseEntity.status(ErrorCode.LIMITE_DE_USO.status())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(ExtracaoProvedorException.class)
    ProblemDetail falhaDoProvedor(ExtracaoProvedorException exception) {
        if (exception.tipo() == ExtracaoProvedorException.Tipo.TIMEOUT) {
            return ApiProblems.of(ErrorCode.TEMPO_LIMITE_EXCEDIDO, "Provider timeout",
                    "The vision provider timed out");
        }
        return ApiProblems.of(ErrorCode.PROVEDOR_INDISPONIVEL, "Provider unavailable",
                "The vision provider is currently unavailable");
    }

    @ExceptionHandler(ArquivoVazioException.class)
    ProblemDetail arquivoVazio(ArquivoVazioException exception) {
        return ApiProblems.of(ErrorCode.ARQUIVO_VAZIO, "Empty file",
                "The uploaded file is empty");
    }

    @ExceptionHandler(FormatoNaoSuportadoException.class)
    ProblemDetail formatoNaoSuportado(FormatoNaoSuportadoException exception) {
        return ApiProblems.of(ErrorCode.FORMATO_NAO_SUPORTADO, "Unsupported file type",
                "The uploaded file type is not supported");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail arquivoMuitoGrande(MaxUploadSizeExceededException exception) {
        return ApiProblems.of(ErrorCode.ARQUIVO_MUITO_GRANDE, "File too large",
                "The uploaded file exceeds the maximum allowed size");
    }
}
