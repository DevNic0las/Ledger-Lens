package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.application.AccountSuggestionService;
import com.github.devnic0las.ledgerlens.ledger.application.PostTransactionService;
import com.github.devnic0las.ledgerlens.ledger.domain.PostResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /transactions}: registra um lançamento de dupla entrada.
 *
 * <ul>
 *   <li>{@code 201} — gravado agora.</li>
 *   <li>{@code 200} — a mesma chave já tinha sido gravada com conteúdo idêntico; o corpo é a
 *       transação <b>original</b>, com os ids dela.</li>
 *   <li>{@code 409} — a chave existe com conteúdo diferente. Não devolve a original em
 *       silêncio: seria esconder que o cliente reenviou outro pedido com a mesma chave.</li>
 *   <li>{@code 422} — pedido interpretável que viola regra de negócio (desbalanceado, menos de
 *       dois lançamentos, valor não positivo, conta inexistente).</li>
 *   <li>{@code 400} — pedido não interpretável (JSON inválido, campo obrigatório ausente,
 *       {@code Idempotency-Key} ausente).</li>
 * </ul>
 *
 * <p><b>Contrato da idempotência:</b> a identidade é o header {@code Idempotency-Key} mais a
 * descrição e o multiconjunto de {@code (conta, direção, valor)}. A descrição é comparada
 * <b>byte a byte</b>, sem {@code trim} e sem normalização: {@code "Pix"} e {@code "Pix "} são
 * pedidos diferentes. Um retry legítimo precisa repetir a descrição exatamente como enviada.
 *
 * <p>O mesmo controller expõe {@code POST /transactions/suggest-account}, que é uma
 * <b>consulta</b>: sugere a conta provável para uma descrição e nunca grava nada.
 */
@RestController
@RequestMapping("/transactions")
class TransactionController {

  private final PostTransactionService service;
  private final AccountSuggestionService suggestionService;

  TransactionController(PostTransactionService service, AccountSuggestionService suggestionService) {
    this.service = service;
    this.suggestionService = suggestionService;
  }

  @PostMapping
  ResponseEntity<TransactionResponse> post(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                           @Valid @RequestBody PostTransactionRequest request) {
    var result = service.post(request.toCommand(idempotencyKey));

    return result.result() == PostResult.POSTED
            ? ResponseEntity.status(201).body(TransactionResponse.of(result.transaction()))
            : ResponseEntity.ok(TransactionResponse.of(result.transaction()));
  }

  /**
   * {@code POST /transactions/suggest-account}: sugere a conta provável para uma descrição.
   *
   * <ul>
   *   <li>{@code 200} — sempre, com {@code {accountId, confidence}}. {@code accountId} é
   *       omitido quando não há conta, quando o provedor não reconhece a descrição ou quando a
   *       confiança fica abaixo do limiar; {@code confidence} aparece sempre.</li>
   *   <li>{@code 400} — corpo inválido: descrição ausente, em branco ou com mais de
   *       {@value #MAX_DESCRIPTION_LENGTH} caracteres; JSON malformado.</li>
   *   <li>{@code 502} — o provedor de sugestão falhou. {@code 500} continua significando bug
   *       nosso; a distinção importa porque a ação do cliente é diferente.</li>
   * </ul>
   *
   * <p><b>Nunca grava.</b> É consulta com efeito nenhum sobre o ledger — nem conta, nem
   * transação, nem lançamento. O serviço é {@code readOnly} e o teste ponta a ponta confere a
   * contagem das três tabelas antes e depois.
   */
  @PostMapping("/suggest-account")
  ResponseEntity<SuggestionResponse> suggestAccount(@Valid @RequestBody SuggestAccountRequest request) {
    var suggestion = suggestionService.suggest(request.description());

    return ResponseEntity.ok(new SuggestionResponse(suggestion.accountId(), suggestion.confidence()));
  }

  /**
   * Corpo da sugestão. O limite de {@value #MAX_DESCRIPTION_LENGTH} caracteres é forma de
   * pedido, não regra contábil, por isso é {@code 400} e mora neste record: uma descrição
   * ilimitada é entrada para um provedor (hoje falso, amanhã um modelo pago) e não há razão
   * para aceitar texto maior do que qualquer descrição real.
   */
  record SuggestAccountRequest(
          @NotBlank @Size(max = MAX_DESCRIPTION_LENGTH,
                  message = "must have at most " + MAX_DESCRIPTION_LENGTH + " characters")
          String description) {
  }

  static final int MAX_DESCRIPTION_LENGTH = 200;
}
