package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.application.CandidateAccountSelector;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Escolhe qual {@link AccountSuggester} o {@code AccountSuggestionService} recebe.
 *
 * <p><b>O fake continua sendo o padrão.</b> A regra é uma só: o adaptador HTTP só é escolhido
 * quando há chave configurada. Sem {@code LEDGERLENS_SUGGESTER_API_KEY} a aplicação sobe
 * exatamente como hoje, com {@link KeywordAccountSuggester} — nenhuma chamada de rede, nenhuma
 * dependência de provedor, o demo público e a suíte inteira seguem funcionando sem chave.
 *
 * <p><b>Um método, um bean.</b> As duas anotações condicionais espelhadas
 * ({@code @ConditionalOnProperty} num adaptador e a negação no outro) seriam mais idiomáticas,
 * mas deixariam a escolha depender da ordem de avaliação e admitiriam o estado "nenhum bean"
 * se as condições divergissem na edição seguinte — quebrando o boot de <i>todo mundo</i>, não
 * só de quem usa IA. Aqui a escolha é um {@code if} visível, e a porta sempre tem exatamente
 * um candidato.
 *
 * <p><b>A chave não tem default no {@code application.yaml}.</b> Ela só entra por variável de
 * ambiente; um valor default num arquivo versionado viraria a "chave do projeto" e acabaria
 * commitada.
 */
@Configuration
class SuggesterConfiguration {

  /** Provedor padrão quando só a chave é configurada, para o caso OpenAI compatível. */
  static final String DEFAULT_BASE_URL = "https://api.openai.com";

  /**
   * Quantas contas no máximo vão para o provedor. Default 30: o suficiente para o modelo ter
   * escolha, e longe do tamanho de uma tabela real. O limite existe porque o custo é por token;
   * um valor baixo demais transforma a sugestão em sorteio, um valor alto demais traz o
   * problema de volta.
   */
  @Bean
  CandidateAccountSelector candidateAccountSelector(
          @Value("${ledgerlens.suggester.max-candidates:30}") int maxCandidates) {
    return new CandidateAccountSelector(maxCandidates);
  }

  /**
   * O timeout é configurado em <b>milissegundos</b>, e não como {@code Duration}. {@code @Value}
   * não converte {@code "10s"} em {@code Duration} sem o {@code ApplicationConversionService}
   * no contexto; depender dele faria o bean só existir em contextos "completos" e quebraria em
   * teste isolado — pior, a falha apareceria como erro de conversão, longe da causa.
   */
  @Bean
  AccountSuggester accountSuggester(
          @Value("${ledgerlens.suggester.api-key:}") String apiKey,
          @Value("${ledgerlens.suggester.base-url:}") String baseUrl,
          @Value("${ledgerlens.suggester.model:gpt-4o-mini}") String model,
          @Value("${ledgerlens.suggester.timeout-ms:10000}") long timeoutMillis,
          @Value("${ledgerlens.suggester.path:}") String path) {
    // isBlank e não isEmpty: chave vazia vinda de um .env mal preenchido é o mesmo que ausente,
    // e um Bearer vazio só produziria um 401 remoto em vez de usar o fake local.
    if (apiKey == null || apiKey.isBlank()) {
      return new KeywordAccountSuggester();
    }
    // base-url e path vazios (propriedade ausente no yaml) caem nos defaults do adaptador:
    // o yaml declara a chave com default vazio, então uma variável não exportada chega aqui
    // como "", não como a string do @Value.
    if (baseUrl == null || baseUrl.isBlank()) {
      baseUrl = DEFAULT_BASE_URL;
    }
    return new HttpAccountSuggester(
            baseUrl, apiKey, model, Duration.ofMillis(timeoutMillis), path);
  }
}
