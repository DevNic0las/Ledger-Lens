package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountPage;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.exception.AccountNotFoundException;
import com.github.devnic0las.ledgerlens.ledger.domain.LedgerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Leitura de contas. Separado de {@link AccountBalanceService} porque o que se lê é outro
 * recurso: a conta em si, não o saldo derivado dela.
 */
@Service
public class AccountQueryService {

  private final AccountRepository accountRepository;
  private final LedgerRepository ledgerRepository;

  public AccountQueryService(AccountRepository accountRepository,
                             LedgerRepository ledgerRepository) {
    this.accountRepository = accountRepository;
    this.ledgerRepository = ledgerRepository;
  }

  /**
   * @throws AccountNotFoundException se a conta não existir. A porta devolve
   *         {@link java.util.Optional#empty()}, então ausência é valor explícito e não se
   *         confunde com falha de infraestrutura.
   */
  @Transactional(readOnly = true)
  public Account findById(UUID id) {
    return accountRepository.findById(id)
            .orElseThrow(() -> new AccountNotFoundException(id));
  }

  /** Lista vazia quando não há conta nenhuma — coleção vazia não é "não encontrado". */
  @Transactional(readOnly = true)
  public List<Account> findAll() {
    return accountRepository.findAll();
  }

  /**
   * Página de contas, em ordem de {@code name, currency}, com o total da tabela.
   *
   * <p>O total existe porque contar contas é barato; no extrato ele não existe pelo motivo
   * oposto. A assimetria é decisão, não esquecimento.
   */
  @Transactional(readOnly = true)
  public AccountPage findPage(int offset, int limit) {
    return accountRepository.findPage(offset, limit);
  }

  /**
   * Página de contas <b>com o saldo derivado de cada item</b>, para a listagem.
   *
   * <p><b>Composição na aplicação:</b> lê a página pela porta de contas e pede os saldos em
   * lote pela porta do ledger, uma query para a página inteira. O controller não calcula
   * saldo e o domínio não o armazena — a junção é orquestração de caso de uso, que é o papel
   * desta camada.
   *
   * <p>A conta que aparece na página sempre existe (veio do banco), então toda ela tem saldo
   * no mapa: {@code 0} quando não há lançamento. Um id ausente do mapa seria conta inexistente,
   * o que não acontece aqui — por isso o {@code getOrDefault} é defesa, não caminho normal.
   */
  @Transactional(readOnly = true)
  public AccountPageWithBalances findPageWithBalances(int offset, int limit) {
    AccountPage page = accountRepository.findPage(offset, limit);

    var balances = ledgerRepository.balancesOf(
            page.accounts().stream().map(Account::id).toList());

    return new AccountPageWithBalances(
            page.accounts().stream()
                    .map(account -> new AccountWithBalance(
                            account, balances.getOrDefault(account.id(), 0L)))
                    .toList(),
            page.total());
  }
}
