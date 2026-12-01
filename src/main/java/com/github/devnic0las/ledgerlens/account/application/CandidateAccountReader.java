package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Lê as contas candidatas à sugestão dentro de uma transação de leitura.
 *
 * <p><b>Por que esta classe existe.</b> A leitura precisa de transação, e a chamada ao
 * provedor precisa ficar <b>fora</b> dela — o adaptador HTTP espera até {@code timeout-ms}.
 * Anotar um método de {@code AccountSuggestionService} e chamá-lo de dentro do próprio serviço
 * não funcionaria: o Spring aplica {@code @Transactional} por proxy, e uma auto-invocação
 * contorna o proxy, deixando o método <b>sem transação nenhuma</b> sem nenhum aviso. Medido em
 * {@code SuggestionHoldsNoTransactionTest.candidateAccountsAreReadInsideATransaction}. Um bean
 * separado garante que a chamada passe pelo proxy.
 *
 * <p>A alternativa seria {@code TransactionTemplate} dentro do serviço, que também funciona e
 * dispensa o bean extra; foi descartada porque o projeto já usa {@code @Transactional}
 * declarativo em toda a camada de aplicação, e misturar os dois estilos no mesmo caso de uso
 * tornaria a demarcação invisível para quem lê o código.
 */
@Service
public class CandidateAccountReader {

  private final AccountRepository accountRepository;

  public CandidateAccountReader(AccountRepository accountRepository) {
    this.accountRepository = accountRepository;
  }

  /**
   * @return todas as contas, já materializadas em memória, para que a transação possa fechar
   *         antes de qualquer chamada de rede.
   */
  @Transactional(readOnly = true)
  public List<Account> read() {
    return accountRepository.findAll();
  }
}
