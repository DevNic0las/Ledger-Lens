package com.github.devnic0las.ledgerlens.api;

import org.springframework.http.HttpStatus;

/**
 * Códigos de erro estáveis da API, para o cliente decidir por máquina em vez de texto.
 *
 * <p><b>Por que um enum e não strings espalhadas.</b> O front mapeia a reação por
 * {@code code}; se cada handler escrevesse a string à mão, um typo viraria um código que
 * nenhum cliente reconhece e nenhum teste pegaria sem conhecer o texto. Com o enum, o
 * compilador garante que o valor existe e o teste compara com a constante.
 *
 * <p><b>O nome do enum não é o código.</b> {@code TRANSACTION_UNBALANCED} é um identificador
 * Java; o valor publicado é o campo {@link #code}, que é o contrato. Renomear a constante
 * sem mudar o código continua compatível.
 *
 * <p><b>O status é parte da definição.</b> Cada código nasce de uma situação com um status
 * HTTP definido; carregar os dois juntos impede um handler de publicar
 * {@code TRANSACTION_UNBALANCED} com 400 por engano.
 *
 * <p>Os códigos ficam fora de {@code ledger/api} e {@code security} para que a borda de
 * contas, a de transações e os filtros de segurança compartilhem o mesmo vocabulário sem que
 * um pacote dependa do outro.
 */
public enum ErrorCode {

  /** Credencial ausente ou inválida. */
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED),

  /** Acesso negado a um usuário autenticado (hoje não ocorre em uso normal). */
  FORBIDDEN(HttpStatus.FORBIDDEN),

  /** Leitura de conta, ou filtro por conta, com id que não existe. */
  ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),

  /** {@code POST /accounts} com {@code (name, currency)} já existente. */
  ACCOUNT_ALREADY_EXISTS(HttpStatus.CONFLICT),

  /** Mesma {@code Idempotency-Key} com conteúdo diferente. */
  IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT),

  /** Transação com menos de dois lançamentos. */
  TRANSACTION_TOO_FEW_ENTRIES(HttpStatus.UNPROCESSABLE_ENTITY),

  /** Débitos diferentes de créditos. */
  TRANSACTION_UNBALANCED(HttpStatus.UNPROCESSABLE_ENTITY),

  /** Lançamento com {@code amountCents <= 0}. */
  TRANSACTION_ENTRY_AMOUNT_NOT_POSITIVE(HttpStatus.UNPROCESSABLE_ENTITY),

  /** Conta citada numa transação não existe. */
  TRANSACTION_ACCOUNT_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),

  /** O provedor externo de sugestão falhou. */
  SUGGESTION_PROVIDER_UNAVAILABLE(HttpStatus.BAD_GATEWAY),

  /** Corpo interpretável mas inválido: campo obrigatório ausente, branco, lista vazia. */
  INVALID_REQUEST_BODY(HttpStatus.BAD_REQUEST),

  /** JSON malformado ou valor que não converte para o tipo do campo. */
  MALFORMED_REQUEST_BODY(HttpStatus.BAD_REQUEST),

  /** Header obrigatório ausente. */
  MISSING_HEADER(HttpStatus.BAD_REQUEST),

  /** Parâmetro de query/path que não converte (id que não é UUID, por exemplo). */
  INVALID_PARAMETER(HttpStatus.BAD_REQUEST),

  /** Cursor de paginação ilegível. */
  INVALID_CURSOR(HttpStatus.BAD_REQUEST),

  /** {@code page}/{@code size}/{@code limit} fora da faixa. */
  INVALID_PAGINATION(HttpStatus.BAD_REQUEST),

  /** Cota do rate limit estourada. */
  RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS);

  private final HttpStatus status;

  ErrorCode(HttpStatus status) {
    this.status = status;
  }

  /** Valor publicado no campo {@code code} do corpo de erro. */
  public String code() {
    return name();
  }

  /** Status HTTP que este código sempre acompanha. */
  public HttpStatus status() {
    return status;
  }
}
