package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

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

  /** Uma porta, um adaptador: dois candidatos quebrariam o boot com NoUniqueBeanDefinition. */
  @Test
  void exactlyOneAdapterIsRegisteredInEitherCase() {
    runner.run(context ->
            assertThat(context.getBeansOfType(AccountSuggester.class)).hasSize(1));
    runner.withPropertyValues("ledgerlens.suggester.api-key=test-key").run(context ->
            assertThat(context.getBeansOfType(AccountSuggester.class)).hasSize(1));
  }
}
