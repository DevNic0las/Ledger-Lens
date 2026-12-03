package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.application.CandidateAccountSelector;
import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A troca de adaptador é a única coisa que a configuração decide, então é ela que precisa de
 * teste: se a chave ausente deixasse de escolher o fake, a suíte e o demo passariam a depender
 * de rede sem ninguém perceber.
 *
 * <p>Usa {@link ApplicationContextRunner} em vez de {@code @SpringBootTest}: subir o contexto
 * inteiro exigiria Postgres/Testcontainers só para conferir qual bean foi criado.
 */
class SuggesterConfigurationTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
          .withUserConfiguration(SuggesterConfiguration.class);

  @Test
  void withoutApiKeyTheFakeIsChosen() {
    runner.run(context -> {
      assertThat(context.getBean(AccountSuggester.class))
              .isInstanceOf(KeywordAccountSuggester.class);
    });
  }

  /** Chave em branco é o que um `.env` mal preenchido produz: tem que valer como ausente. */
  @Test
  void blankApiKeyStillChoosesTheFake() {
    runner.withPropertyValues("ledgerlens.suggester.api-key=   ").run(context -> {
      assertThat(context.getBean(AccountSuggester.class))
              .isInstanceOf(KeywordAccountSuggester.class);
    });
  }

  @Test
  void withApiKeyTheHttpAdapterIsChosen() {
    runner.withPropertyValues("ledgerlens.suggester.api-key=test-key").run(context -> {
      assertThat(context.getBean(AccountSuggester.class))
              .isInstanceOf(HttpAccountSuggester.class);
    });
  }

  /** O limite do seletor vem da propriedade, com default 30 quando ela falta. */
  @Test
  void selectorLimitComesFromTheProperty() {
    runner.run(context -> {
      var selector = context.getBean(CandidateAccountSelector.class);
      assertThat(selector.select("x", manyAccounts(40))).hasSize(30);
    });
    runner.withPropertyValues("ledgerlens.suggester.max-candidates=5").run(context -> {
      var selector = context.getBean(CandidateAccountSelector.class);
      assertThat(selector.select("x", manyAccounts(40))).hasSize(5);
    });
  }

  /**
   * O path do endpoint vem da propriedade, e o default continua sendo o dialeto OpenAI. A
   * asserção lê a URL montada, e não só o tipo do bean: é a URL que decide se o provedor
   * responde 200 ou 404.
   */
  @Test
  void endpointPathComesFromTheProperty() throws Exception {
    runner.withPropertyValues("ledgerlens.suggester.api-key=test-key",
                    "ledgerlens.suggester.base-url=https://exemplo.test",
                    "ledgerlens.suggester.path=api/v3/chat/completions")
            .run(context -> assertThat(endpointOf(context.getBean(AccountSuggester.class)))
                    .isEqualTo("https://exemplo.test/api/v3/chat/completions"));

    runner.withPropertyValues("ledgerlens.suggester.api-key=test-key",
                    "ledgerlens.suggester.base-url=https://exemplo.test")
            .run(context -> assertThat(endpointOf(context.getBean(AccountSuggester.class)))
                    .isEqualTo("https://exemplo.test/v1/chat/completions"));
  }

  private static String endpointOf(AccountSuggester suggester) {
    try {
      var field = HttpAccountSuggester.class.getDeclaredField("endpoint");
      field.setAccessible(true);
      return String.valueOf(field.get(suggester));
    } catch (ReflectiveOperationException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** Uma porta, um adaptador: dois candidatos quebrariam o boot com NoUniqueBeanDefinition. */
  @Test
  void exactlyOneAdapterIsRegisteredInEitherCase() {
    runner.run(context ->
            assertThat(context.getBeansOfType(AccountSuggester.class)).hasSize(1));
    runner.withPropertyValues("ledgerlens.suggester.api-key=test-key").run(context ->
            assertThat(context.getBeansOfType(AccountSuggester.class)).hasSize(1));
  }

  private static List<Account> manyAccounts(int count) {
    return java.util.stream.IntStream.rangeClosed(1, count)
            .mapToObj(i -> new Account(new UUID(i, 0L), "Conta " + String.format("%02d", i),
                    "BRL", com.github.devnic0las.ledgerlens.account.domain.AccountType.EXPENSE))
            .toList();
  }
}
