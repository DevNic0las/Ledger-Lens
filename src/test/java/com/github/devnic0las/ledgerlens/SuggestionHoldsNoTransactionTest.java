package com.github.devnic0las.ledgerlens;

import com.github.devnic0las.ledgerlens.account.application.AccountSuggestionService;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountRepository;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.infra.KeywordAccountSuggester;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * O provedor de sugestão é chamado por rede — até 10 segundos no adaptador HTTP. Se essa
 * chamada acontecer dentro da transação do caso de uso, a conexão do banco fica presa durante
 * toda a espera e um punhado de sugestões concorrentes esgota o pool.
 *
 * <p>Duas condições são medidas em vez de cronometradas, lendo
 * {@link TransactionSynchronizationManager#isActualTransactionActive()} no instante exato de
 * cada operação:
 *
 * <ol>
 *   <li>a <b>leitura</b> das candidatas tem transação ativa — se não tiver, o problema descrito
 *       aqui nem existe, e sim outro, pior: {@code @Transactional} num método auto-invocado é
 *       ignorado pelo proxy;</li>
 *   <li>a <b>chamada ao provedor</b> não tem.</li>
 * </ol>
 *
 * <p>Com o fake a espera era instantânea e o problema era invisível; com o adaptador HTTP ele
 * passa a custar conexão.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class,
        SuggestionHoldsNoTransactionTest.ObservingConfig.class})
class SuggestionHoldsNoTransactionTest {

  @Autowired
  AccountSuggestionService service;

  @Autowired
  JdbcClient jdbc;

  @Autowired
  Observations observations;

  @Test
  void candidateAccountsAreReadInsideATransaction() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    insertAccount("Mercado");

    service.suggest("Compra no mercado");

    assertTrue(observations.readInsideTransaction.get(),
            "@Transactional num método auto-invocado é ignorado pelo proxy: a leitura ficou sem transação");
  }

  @Test
  void providerIsCalledWithNoTransactionHeld() {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    insertAccount("Mercado");

    service.suggest("Compra no mercado");

    assertTrue(observations.providerCalled.get(), "o provedor deveria ser chamado");
    assertFalse(observations.providerInsideTransaction.get(),
            "chamada remota com transação ativa prende a conexão do banco por toda a espera");
  }

  private void insertAccount(String name) {
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, 'EXPENSE', 'BRL')")
            .param("id", UUID.randomUUID())
            .param("name", name)
            .update();
  }

  /** Estado observado nas bordas: repositório e provedor. */
  static class Observations {
    final AtomicBoolean readInsideTransaction = new AtomicBoolean();
    final AtomicBoolean providerCalled = new AtomicBoolean();
    final AtomicBoolean providerInsideTransaction = new AtomicBoolean();
  }

  @TestConfiguration
  static class ObservingConfig {

    @Bean
    Observations observations() {
      return new Observations();
    }

    /**
     * Decora o {@link AccountRepository} real registrando se a leitura viu transação ativa.
     * Um {@link BeanPostProcessor} é usado em vez de um {@code @Primary} para não trocar o
     * bean do contexto — assim o teste mede exatamente o que a aplicação usa.
     */
    @Bean
    static BeanPostProcessor observingRepositoryPostProcessor(Observations observations) {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof AccountRepository delegate)
                  || bean instanceof ObservingRepository) {
            return bean;
          }
          return new ObservingRepository(delegate, observations);
        }
      };
    }

    /**
     * {@code @Primary} é obrigatório: a configuração da aplicação registra o adaptador real
     * para a mesma porta, e sem esta marca o Spring injetaria o real em vez do observador —
     * o teste então mediria o estado errado e passaria sem provar nada.
     */
    @Bean
    @Primary
    AccountSuggester observingSuggester(Observations observations) {
      return new ObservingSuggester(observations);
    }
  }

  record ObservingRepository(AccountRepository delegate, Observations observations)
          implements AccountRepository {

    @Override
    public List<Account> findAll() {
      observations.readInsideTransaction.set(
              TransactionSynchronizationManager.isActualTransactionActive());
      return delegate.findAll();
    }

    @Override
    public Optional<Account> findById(UUID id) {
      return delegate.findById(id);
    }

    @Override
    public java.util.Map<UUID, Account> findAllByIds(java.util.Set<UUID> ids) {
      return delegate.findAllByIds(ids);
    }

    @Override
    public void save(Account account) {
      delegate.save(account);
    }

    @Override
    public com.github.devnic0las.ledgerlens.account.domain.AccountPage findPage(int offset, int limit) {
      return delegate.findPage(offset, limit);
    }
  }

  static class ObservingSuggester implements AccountSuggester {

    private final KeywordAccountSuggester delegate = new KeywordAccountSuggester();
    private final Observations observations;
    private final AtomicReference<Boolean> transactionActive = new AtomicReference<>();

    ObservingSuggester(Observations observations) {
      this.observations = observations;
    }

    @Override
    public Suggestion suggest(String description, List<Account> accounts) {
      boolean active = TransactionSynchronizationManager.isActualTransactionActive();
      transactionActive.set(active);
      observations.providerInsideTransaction.set(active);
      observations.providerCalled.set(true);
      return delegate.suggest(description, accounts);
    }
  }
}
