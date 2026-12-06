package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.domain.exception.AccountAlreadyExistsException;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.AccountsNotFoundException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.IdempotencyConflictException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.InvalidEntryException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.InvalidTransactionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Tradução de exceção para HTTP, no formato RFC 9457 ({@code application/problem+json}).
 *
 * <p>O critério não é o tipo da exceção, é a natureza da falha:
 * <ul>
 *   <li><b>400</b> — pedido não interpretável: JSON inválido, campo obrigatório ausente,
 *       header ausente, valor que não converte.</li>
 *   <li><b>422</b> — pedido interpretável que viola regra de negócio: desbalanceado, menos de
 *       dois lançamentos, valor não positivo, conta inexistente citada na transação.</li>
 *   <li><b>409</b> — pedido válido que conflita com estado existente: chave de idempotência
 *       reutilizada com outro conteúdo, conta com nome e moeda já existentes.</li>
 *   <li><b>404</b> — recurso lido não existe.</li>
 *   <li><b>502</b> — o provedor externo de sugestão falhou. Não é bug nosso nem erro do
 *       cliente: quem está indisponível é o serviço do qual dependemos.</li>
 *   <li><b>500</b> — bug: colisão de PK, estado impossível, {@code IllegalArgumentException}
 *       genérico.</li>
 * </ul>
 *
 * <p>Não existe handler para {@link IllegalArgumentException} genérico de propósito: mapeá-lo
 * para 422 transformaria bug de programação em "o pedido do cliente está errado". Só as
 * exceções de negócio nomeadas recebem 422.
 */
@RestControllerAdvice
class ApiExceptionHandler {

  /** Transação que não fecha (menos de dois lançamentos, débitos ≠ créditos). */
  @ExceptionHandler(InvalidTransactionException.class)
  ProblemDetail invalidTransaction(InvalidTransactionException exception) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule violated", exception.getMessage());
  }

  /** Lançamento com valor não positivo. */
  @ExceptionHandler(InvalidEntryException.class)
  ProblemDetail invalidEntry(InvalidEntryException exception) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule violated", exception.getMessage());
  }

  /** Conta citada numa transação que não existe. Lista exatamente os ids que faltam. */
  @ExceptionHandler(AccountsNotFoundException.class)
  ProblemDetail accountsNotFound(AccountsNotFoundException exception) {
    var problem = problem(HttpStatus.UNPROCESSABLE_ENTITY, "Accounts not found",
            "Some accounts referenced by the transaction do not exist");
    problem.setProperty("missingAccountIds", exception.missingAccountIds());
    return problem;
  }

  /** Leitura de conta que não existe: o recurso pedido pela URL não está lá. */
  @ExceptionHandler(AccountNotFoundException.class)
  ProblemDetail accountNotFound(AccountNotFoundException exception) {
    return problem(HttpStatus.NOT_FOUND, "Account not found", exception.getMessage());
  }

  /** Unicidade `(name, currency)` violada: conflito com estado existente, não erro do pedido. */
  @ExceptionHandler(AccountAlreadyExistsException.class)
  ProblemDetail accountAlreadyExists(AccountAlreadyExistsException exception) {
    return problem(HttpStatus.CONFLICT, "Account already exists", exception.getMessage());
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  ProblemDetail idempotencyConflict(IdempotencyConflictException exception) {
    return problem(HttpStatus.CONFLICT, "Idempotency key conflict", exception.getMessage());
  }

  /**
   * Falha do provedor de sugestão. O {@code detail} é fixo: a causa original fica no log e
   * nunca no corpo. Uma mensagem de provedor pode conter URL interna, nome de modelo ou
   * fragmento de prompt, e nada disso pertence à resposta HTTP.
   */
  @ExceptionHandler(SuggestionProviderException.class)
  ProblemDetail suggestionProviderFailed(SuggestionProviderException exception) {
    return problem(HttpStatus.BAD_GATEWAY, "Suggestion provider failed",
            "The account suggestion provider is currently unavailable");
  }

  /** JSON malformado ou valor que não converte para o tipo do campo. */
  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail unreadableBody(HttpMessageNotReadableException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Malformed request body",
            "The request body could not be read as valid JSON for this endpoint");
  }

  @ExceptionHandler(MissingRequestHeaderException.class)
  ProblemDetail missingHeader(MissingRequestHeaderException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Missing required header",
            "Required header is missing: " + exception.getHeaderName());
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail argumentTypeMismatch(MethodArgumentTypeMismatchException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid parameter",
            "Parameter could not be converted: " + exception.getName());
  }

  /** Bean Validation: campo obrigatório ausente, texto em branco, lista vazia. */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail invalidBody(MethodArgumentNotValidException exception) {
    var problem = problem(HttpStatus.BAD_REQUEST, "Invalid request body",
            "One or more fields are missing or invalid");
    problem.setProperty("errors", exception.getBindingResult().getFieldErrors().stream()
            .map(error -> error.getField() + ": " + error.getDefaultMessage())
            .toList());
    return problem;
  }

  /**
   * Cursor ilegível ou {@code limit} fora da faixa: o token e o número vêm do cliente, então é
   * pedido malformado ({@code 400}), não falha nossa. Sem este handler, um token torto viraria
   * {@code 500} — e um bug do cliente apareceria como indisponibilidade do servidor.
   */
  @ExceptionHandler(CursorCodec.InvalidCursorException.class)
  ProblemDetail invalidCursor(CursorCodec.InvalidCursorException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid cursor",
            exception.getMessage());
  }

  @ExceptionHandler(com.github.devnic0las.ledgerlens.account.api.InvalidAccountPageException.class)
  ProblemDetail invalidAccountPage(
          com.github.devnic0las.ledgerlens.account.api.InvalidAccountPageException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid pagination", exception.getMessage());
  }

  @ExceptionHandler(InvalidPageSizeException.class)
  ProblemDetail invalidPageSize(InvalidPageSizeException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid page size", exception.getMessage());
  }

  private static ProblemDetail problem(HttpStatus status, String title, String detail) {
    var problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setTitle(title);
    return problem;
  }
}
