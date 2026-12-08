package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.domain.exception.AccountAlreadyExistsException;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import com.github.devnic0las.ledgerlens.api.ApiProblems;
import com.github.devnic0las.ledgerlens.api.ErrorCode;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.AccountsNotFoundException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.IdempotencyConflictException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.InvalidEntryException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.TooFewEntriesException;
import com.github.devnic0las.ledgerlens.ledger.domain.exception.UnbalancedTransactionException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
 *       header ausente, valor que não converte, cursor ilegível, página fora da faixa.</li>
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
 * <p><b>Todo erro daqui carrega {@code code} e {@code message}, além dos campos do RFC 9457.</b>
 * O front decide por {@code code}, nunca por texto; {@link ApiProblems} garante que os dois
 * campos andam juntos e que o {@code code} pertence ao vocabulário fechado de
 * {@link ErrorCode}. Erros que nenhum handler nosso trata (405, 415, 406, rota inexistente)
 * continuam saindo em {@code problem+json} — pela propriedade
 * {@code spring.mvc.problemdetails.enabled} — mas sem {@code code}, e o cliente decide pelo
 * status nesse caso.
 *
 * <p>Não existe handler para {@link IllegalArgumentException} genérico de propósito: mapeá-lo
 * para 422 transformaria bug de programação em "o pedido do cliente está errado". Só as
 * exceções de negócio nomeadas recebem 422.
 *
 * <p><b>{@code @Order(HIGHEST_PRECEDENCE)} é necessário, não decorativo.</b> O Boot
 * auto-configura um {@code @ControllerAdvice} próprio ({@code ProblemDetailsExceptionHandler},
 * {@code @Order(0)}) quando {@code spring.mvc.problemdetails.enabled} está ligado. Esse advice
 * também trata {@code MethodArgumentNotValidException},
 * {@code HttpMessageNotReadableException}, {@code MissingRequestHeaderException} e
 * {@code MethodArgumentTypeMismatchException} — e, vindo antes, era ele quem respondia no 400,
 * deixando os handlers deste arquivo como código morto (o 400 saía com o {@code detail}
 * genérico do Spring, "Required header 'X' is not present."). Ordenar este advice primeiro é o
 * que faz o 400 carregar {@code code} e {@code message}. Os erros que ele não cobre — 405,
 * 415, 406, rota inexistente — continuam sendo respondidos pelo advice do Boot, em
 * {@code problem+json}, o que é o comportamento contratado.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ApiExceptionHandler {

  /** Transação com menos de dois lançamentos. */
  @ExceptionHandler(TooFewEntriesException.class)
  ProblemDetail tooFewEntries(TooFewEntriesException exception) {
    return ApiProblems.of(ErrorCode.TRANSACTION_TOO_FEW_ENTRIES,
            "Business rule violated", exception.getMessage());
  }

  /** Transação que não fecha: débitos ≠ créditos. */
  @ExceptionHandler(UnbalancedTransactionException.class)
  ProblemDetail unbalancedTransaction(UnbalancedTransactionException exception) {
    return ApiProblems.of(ErrorCode.TRANSACTION_UNBALANCED,
            "Business rule violated", exception.getMessage());
  }

  /**
   * Base das duas violações contábeis. Cobre um adaptador futuro que instancie a base — hoje
   * ela é abstrata — sem deixar a exceção cair no 500.
   */
  @ExceptionHandler(com.github.devnic0las.ledgerlens.ledger.domain.exception.InvalidTransactionException.class)
  ProblemDetail invalidTransaction(
          com.github.devnic0las.ledgerlens.ledger.domain.exception.InvalidTransactionException exception) {
    return ApiProblems.of(ErrorCode.TRANSACTION_UNBALANCED,
            "Business rule violated", exception.getMessage());
  }

  /** Lançamento com valor não positivo. */
  @ExceptionHandler(InvalidEntryException.class)
  ProblemDetail invalidEntry(InvalidEntryException exception) {
    return ApiProblems.of(ErrorCode.TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE,
            "Business rule violated", exception.getMessage());
  }

  /** Conta citada numa transação que não existe. Lista exatamente os ids que faltam. */
  @ExceptionHandler(AccountsNotFoundException.class)
  ProblemDetail accountsNotFound(AccountsNotFoundException exception) {
    var problem = ApiProblems.of(ErrorCode.TRANSACTION_ACCOUNT_NOT_FOUND,
            "Accounts not found",
            "Some accounts referenced by the transaction do not exist");
    problem.setProperty("missingAccountIds", exception.missingAccountIds());
    return problem;
  }

  /** Leitura de conta que não existe: o recurso pedido pela URL não está lá. */
  @ExceptionHandler(AccountNotFoundException.class)
  ProblemDetail accountNotFound(AccountNotFoundException exception) {
    return ApiProblems.of(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found", exception.getMessage());
  }

  /** Unicidade `(name, currency)` violada: conflito com estado existente, não erro do pedido. */
  @ExceptionHandler(AccountAlreadyExistsException.class)
  ProblemDetail accountAlreadyExists(AccountAlreadyExistsException exception) {
    return ApiProblems.of(ErrorCode.ACCOUNT_ALREADY_EXISTS,
            "Account already exists", exception.getMessage());
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  ProblemDetail idempotencyConflict(IdempotencyConflictException exception) {
    return ApiProblems.of(ErrorCode.IDEMPOTENCY_KEY_CONFLICT,
            "Idempotency key conflict", exception.getMessage());
  }

  /**
   * Falha do provedor de sugestão. O {@code detail} é fixo: a causa original fica no log e
   * nunca no corpo. Uma mensagem de provedor pode conter URL interna, nome de modelo ou
   * fragmento de prompt, e nada disso pertence à resposta HTTP.
   */
  @ExceptionHandler(SuggestionProviderException.class)
  ProblemDetail suggestionProviderFailed(SuggestionProviderException exception) {
    return ApiProblems.of(ErrorCode.SUGGESTION_PROVIDER_UNAVAILABLE,
            "Suggestion provider failed",
            "The account suggestion provider is currently unavailable");
  }

  /** JSON malformado ou valor que não converte para o tipo do campo. */
  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail unreadableBody(HttpMessageNotReadableException exception) {
    return ApiProblems.of(ErrorCode.MALFORMED_REQUEST_BODY, "Malformed request body",
            "The request body could not be read as valid JSON for this endpoint");
  }

  @ExceptionHandler(MissingRequestHeaderException.class)
  ProblemDetail missingHeader(MissingRequestHeaderException exception) {
    return ApiProblems.of(ErrorCode.MISSING_HEADER, "Missing required header",
            "Required header is missing: " + exception.getHeaderName());
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail argumentTypeMismatch(MethodArgumentTypeMismatchException exception) {
    return ApiProblems.of(ErrorCode.INVALID_PARAMETER, "Invalid parameter",
            "Parameter could not be converted: " + exception.getName());
  }

  /** Bean Validation: campo obrigatório ausente, texto em branco, lista vazia. */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail invalidBody(MethodArgumentNotValidException exception) {
    var problem = ApiProblems.of(ErrorCode.INVALID_REQUEST_BODY, "Invalid request body",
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
    return ApiProblems.of(ErrorCode.INVALID_CURSOR, "Invalid cursor", exception.getMessage());
  }

  @ExceptionHandler(com.github.devnic0las.ledgerlens.account.api.InvalidAccountPageException.class)
  ProblemDetail invalidAccountPage(
          com.github.devnic0las.ledgerlens.account.api.InvalidAccountPageException exception) {
    return ApiProblems.of(ErrorCode.INVALID_PAGINATION,
            "Invalid pagination", exception.getMessage());
  }

  @ExceptionHandler(InvalidPageSizeException.class)
  ProblemDetail invalidPageSize(InvalidPageSizeException exception) {
    return ApiProblems.of(ErrorCode.INVALID_PAGINATION, "Invalid page size", exception.getMessage());
  }

  /** Reservado para um handler futuro montar um problema com status explícito e code. */
  static ProblemDetail problem(HttpStatus status, ErrorCode code, String title, String message) {
    return ApiProblems.of(status, code, title, message);
  }
}
