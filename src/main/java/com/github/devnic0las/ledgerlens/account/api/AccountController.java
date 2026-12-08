package com.github.devnic0las.ledgerlens.account.api;

import com.github.devnic0las.ledgerlens.account.application.AccountBalanceService;
import com.github.devnic0las.ledgerlens.account.application.AccountPageWithBalances;
import com.github.devnic0las.ledgerlens.account.application.AccountQueryService;
import com.github.devnic0las.ledgerlens.account.application.AccountWithBalance;
import com.github.devnic0las.ledgerlens.account.application.CreateAccountCommand;
import com.github.devnic0las.ledgerlens.account.application.CreateAccountService;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

/**
 * Contas: criação e leitura.
 *
 * <ul>
 *   <li>{@code POST /accounts} — {@code 201} com o id gerado e {@code Location} em
 *       {@code /accounts/{id}}; {@code 409} se {@code (name, currency)} já existir;
 *       {@code 400} para corpo inválido.</li>
 *   <li>{@code GET /accounts} — {@code 200} com envelope {@code {items, page, size, total}},
 *       e cada item traz {@code balanceCents} (saldo derivado, em centavos). Lista vazia é
 *       {@code {"items":[]}} com {@code 200}, não 404.</li>
 *   <li>{@code GET /accounts/{id}} — {@code 200}, {@code 404} se não existir, {@code 400} se o
 *       id da URL não for UUID.</li>
 *   <li>{@code GET /accounts/{id}/balance} — saldo derivado, em centavos. Mesmos status.</li>
 * </ul>
 */
@RestController
@RequestMapping("/accounts")
class AccountController {

  /** Default de página: um plano de contas típico cabe em uma resposta só. */
  static final int DEFAULT_PAGE_SIZE = 50;

  /** Teto de página: acima disso a resposta deixa de ser previsível. */
  static final int MAX_PAGE_SIZE = 200;

  private final AccountBalanceService balanceService;
  private final AccountQueryService queryService;
  private final CreateAccountService createService;

  AccountController(AccountBalanceService balanceService,
                    AccountQueryService queryService,
                    CreateAccountService createService) {
    this.balanceService = balanceService;
    this.queryService = queryService;
    this.createService = createService;
  }

  @PostMapping
  ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
    Account account = createService.create(request.toCommand());

    return ResponseEntity
            .created(URI.create("/accounts/" + account.id()))
            .body(AccountResponse.of(account));
  }

  /**
   * {@code GET /accounts?page=&size=} — página de contas, com o total.
   *
   * <ul>
   *   <li>{@code 200} — sempre que o pedido é válido, inclusive com zero contas.</li>
   *   <li>{@code 400} — {@code page} ou {@code size} fora da faixa.</li>
   * </ul>
   *
   * <p><b>Envelope, não array.</b> O array puro não comporta {@code total} nem a posição da
   * página, e sem eles o cliente não sabe quantas páginas existem. A troca quebra o contrato
   * antigo de propósito: lista vazia continua sendo {@code 200}, agora com
   * {@code items: []} — a coleção existe, só não tem elemento.
   *
   * <p><b>{@code page} é 0-based.</b> É o que o {@code offset} do repositório já significa;
   * converter para 1-based na borda só criaria duas convenções no mesmo projeto.
   *
   * <p><b>Cada item traz {@code balanceCents}.</b> O saldo é derivado dos lançamentos e
   * composto pela camada de aplicação numa leitura em lote — uma query para a página inteira,
   * não uma por conta. O cálculo é o mesmo de {@code GET /accounts/{id}/balance}, e conta sem
   * lançamento vale {@code 0}. Nenhum saldo é armazenado.
   */
  @GetMapping
  ResponseEntity<AccountPageResponse> list(
          @RequestParam(required = false) Integer page,
          @RequestParam(required = false) Integer size) {
    int pageIndex = page == null ? 0 : page;
    int pageSize = size == null ? DEFAULT_PAGE_SIZE : size;
    if (pageIndex < 0) {
      throw new InvalidAccountPageException("page must not be negative, got " + pageIndex);
    }
    if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
      throw new InvalidAccountPageException(
              "size must be between 1 and " + MAX_PAGE_SIZE + ", got " + pageSize);
    }

    var result = queryService.findPageWithBalances(pageIndex * pageSize, pageSize);

    return ResponseEntity.ok(AccountPageResponse.of(result, pageIndex, pageSize));
  }

  @GetMapping("/{id}")
  ResponseEntity<AccountResponse> byId(@PathVariable UUID id) {
    return ResponseEntity.ok(AccountResponse.of(queryService.findById(id)));
  }

  @GetMapping("/{id}/balance")
  ResponseEntity<BalanceResponse> balance(@PathVariable UUID id) {
    return ResponseEntity.ok(new BalanceResponse(id, balanceService.balanceOf(id)));
  }

  /**
   * Corpo de criação. {@code currency} é validado na forma ({@code [A-Z]{3}}) e {@code type}
   * como enum: pedido malformado responde 400 antes de qualquer escrita.
   */
  record CreateAccountRequest(@NotBlank String name,
                              @NotBlank @Pattern(regexp = "[A-Z]{3}",
                                      message = "must be three upper-case letters (ISO 4217)") String currency,
                              @NotNull AccountType type) {

    CreateAccountCommand toCommand() {
      return new CreateAccountCommand(name, currency, type);
    }
  }

  /**
   * Atributos da conta. <b>Sem saldo</b>: esta resposta é compartilhada por
   * {@code POST /accounts} e {@code GET /accounts/{id}}, e o contrato desses dois não ganha
   * {@code balanceCents}. Saldo de uma conta é {@code GET /accounts/{id}/balance}.
   */
  record AccountResponse(UUID id, String name, String currency, String type) {

    static AccountResponse of(Account account) {
      return new AccountResponse(account.id(), account.name(), account.currency(), account.type().name());
    }
  }

  /**
   * Item da <b>listagem</b>: os atributos da conta mais o saldo derivado.
   *
   * <p>Record separado de propósito. {@code balanceCents} só existe em {@code GET /accounts};
   * colocar o campo em {@link AccountResponse} o faria aparecer também no {@code POST
   * /accounts} e no {@code GET /accounts/{id}}, mudando um contrato que não devia mudar.
   */
  record AccountWithBalanceResponse(UUID id, String name, String currency, String type,
                                    long balanceCents) {

    static AccountWithBalanceResponse of(AccountWithBalance item) {
      var account = item.account();
      return new AccountWithBalanceResponse(
              account.id(), account.name(), account.currency(), account.type().name(),
              item.balanceCents());
    }
  }

  record BalanceResponse(UUID accountId, long balanceCents) {
  }

  /**
   * Envelope da listagem. {@code total} vem do banco, não do tamanho de {@code items}: é o
   * total da tabela, que é o que permite ao cliente calcular quantas páginas existem.
   */
  record AccountPageResponse(List<AccountWithBalanceResponse> items,
                             int page, int size, long total) {

    static AccountPageResponse of(AccountPageWithBalances result, int page, int size) {
      return new AccountPageResponse(
              result.items().stream().map(AccountWithBalanceResponse::of).toList(),
              page, size, result.total());
    }
  }
}
