package com.github.devnic0las.ledgerlens.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Fábrica dos {@link ProblemDetail} da API, para que todos os erros de negócio carreguem os
 * dois campos estáveis do contrato: {@code code} e {@code message}.
 *
 * <p><b>Por que {@code message} além de {@code detail}.</b> O RFC 9457 já define
 * {@code detail}; {@code message} existe porque o front decidiu mapear a reação por
 * {@code code} e exibir {@code message}. Manter os dois iguais hoje deixa a porta aberta para
 * separar "texto para máquina" de "texto para humano" amanhã sem quebrar cliente.
 *
 * <p><b>{@code code} é sempre o valor do enum</b>, nunca uma string montada no handler: assim
 * o compilador cobre o typo e o contrato tem uma fonte única.
 *
 * <p>Vive no pacote {@code api} (e não em {@code ledger/api} ou {@code security}) para que a
 * borda de contas, a de transações, os filtros de rate limit e os handlers de autenticação
 * produzam o mesmo formato.
 */
public final class ApiProblems {

  private ApiProblems() {
  }

  /**
   * Problema com {@code code} e {@code message} preenchidos a partir do código.
   *
   * @param code código estável; define o status HTTP
   * @param title resumo legível, específico da situação
   * @param message texto legível para o cliente — vira {@code detail} e {@code message}
   */
  public static ProblemDetail of(ErrorCode code, String title, String message) {
    return of(code.status(), code, title, message);
  }

  /**
   * Variante em que o status vem explícito. Existe só para os casos em que o
   * {@link ErrorCode} representa uma situação e o status precisa seguir outro — hoje nenhum,
   * mas mantém a fábrica fechada para extensão sem expor {@code ProblemDetail.setProperty}
   * aos handlers.
   */
  public static ProblemDetail of(HttpStatus status, ErrorCode code, String title, String message) {
    var problem = ProblemDetail.forStatusAndDetail(status, message);
    problem.setTitle(title);
    problem.setProperty("code", code.code());
    problem.setProperty("message", message);
    return problem;
  }
}
