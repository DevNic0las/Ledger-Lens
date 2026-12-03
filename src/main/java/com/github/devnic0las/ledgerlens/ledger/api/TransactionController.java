package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.account.application.AccountSuggestionService;
import com.github.devnic0las.ledgerlens.ledger.application.ListTransactionsService;
import com.github.devnic0las.ledgerlens.ledger.application.PostTransactionService;
import com.github.devnic0las.ledgerlens.ledger.domain.PostResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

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

  /** Default de página: uma tela de histórico, e longe do tamanho de uma tabela real. */
  static final int DEFAULT_PAGE_SIZE = 25;

  /** Teto de página: acima disso o custo deixa de ser previsível para quem serve. */
  static final int MAX_PAGE_SIZE = 100;

  private final PostTransactionService service;
  private final AccountSuggestionService suggestionService;
  private final ListTransactionsService listService;

  TransactionController(PostTransactionService service,
                        AccountSuggestionService suggestionService,
                        ListTransactionsService listService) {
    this.service = service;
    this.suggestionService = suggestionService;
    this.listService = listService;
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
   * {@code GET /transactions}: extrato paginado, das transações mais recentes para as mais
   * antigas.
   *
   * <ul>
   *   <li>{@code 200} — sempre que o pedido é válido, inclusive quando não há transação
   *       nenhuma ({@code items} vazio e {@code nextCursor} nulo).</li>
   *   <li>{@code 400} — {@code limit} fora de {@code [1, 100]} ou {@code cursor} que não é um
   *       token válido.</li>
   *   <li>{@code 404} — {@code accountId} que não existe.</li>
   * </ul>
   *
   * <p><b>{@code accountId} filtra o extrato de uma conta.</b> A transação aparece uma vez,
   * com todos os lançamentos — inclusive os das outras contas da mesma transação. Conta
   * inexistente é {@code 404}, como em {@code GET /accounts/{id}}; conta sem lançamento é
   * {@code 200} com {@code items} vazio. As duas respostas são diferentes porque a ação do
   * cliente é diferente.
   *
   * <p><b>Paginação por keyset, não por {@code page}.</b> O cliente recebe {@code nextCursor}
   * e devolve em {@code ?cursor=}. {@code OFFSET} deslocaria a janela a cada transação nova, e
   * um extrato muda o tempo todo — o cliente veria item repetido ou pularia um. O preço é não
   * haver {@code total}: contar a tabela inteira anularia o ganho de paginar.
   *
   * <p><b>{@code limit} acima do teto é {@code 400}, não corte silencioso.</b> Devolver 100
   * quando o cliente pediu 1000 esconderia que o pedido não foi atendido; ele acharia que a
   * página acabou.
   */
  @GetMapping
  ResponseEntity<TransactionPageResponse> list(
          @RequestParam(required = false) String cursor,
          @RequestParam(required = false) Integer limit,
          @RequestParam(required = false) UUID accountId) {
    int pageSize = limit == null ? DEFAULT_PAGE_SIZE : limit;
    if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
      throw new InvalidPageSizeException(pageSize);
    }

    var decodedCursor = CursorCodec.decode(cursor);

    var page = accountId == null
            ? listService.list(decodedCursor, pageSize)
            : listService.listByAccount(accountId, decodedCursor, pageSize);

    return ResponseEntity.ok(TransactionPageResponse.of(page, CursorCodec::encode));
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
