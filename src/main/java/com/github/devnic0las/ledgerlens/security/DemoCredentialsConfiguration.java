package com.github.devnic0las.ledgerlens.security;

import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Amarra as credenciais da demo às propriedades {@code ledgerlens.demo.username} e
 * {@code ledgerlens.demo.password}.
 *
 * <p>{@code application.yaml} liga essas propriedades a {@code DEMO_USER}/{@code DEMO_PASSWORD}
 * <b>sem default</b>: ausentes, chegariam como vazio e {@link DemoCredentials} derruba a
 * subida com mensagem clara. Os perfis {@code dev} e {@code test} definem {@code demo}/{@code
 * demo} explicitamente — só eles têm credencial fixa.
 */
@Configuration
class DemoCredentialsConfiguration {

  @Bean
  DemoCredentials demoCredentials(Environment environment) {
    return new DemoCredentials(
            environment.getProperty("ledgerlens.demo.username"),
            environment.getProperty("ledgerlens.demo.password"));
  }

  /**
   * O filtro é um bean explícito (não {@code @Component}) para que a posição dele na cadeia
   * do Spring Security fique visível numa única configuração.
   */
  @Bean
  RateLimitFilter rateLimitFilter(RateLimitProperties properties,
                                  tools.jackson.databind.ObjectMapper objectMapper) {
    return new RateLimitFilter(properties, objectMapper);
  }
}
