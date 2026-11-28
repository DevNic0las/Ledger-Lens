package com.github.devnic0las.ledgerlens.account.infra;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Sugeridor falso, por palavras-chave. Existe por dois motivos: testes e o demo público.
 *
 * <p><b>Não é um modelo de IA.</b> Não há rede, nem embeddings, nem dependência de provedor:
 * é casamento de palavras com o nome da conta. Isso é intencional nesta etapa, que entrega só
 * o contrato — e é o que torna o resultado <b>determinístico</b>: a mesma entrada produz
 * sempre a mesma sugestão, em qualquer máquina e em qualquer ordem de execução. Um fake que
 * variasse entre execuções tornaria os testes não confiáveis e o demo não reproduzível.
 *
 * <p><b>Regra de pontuação.</b> O nome da conta é quebrado em palavras; a confiança é a fração
 * dessas palavras que aparece na descrição. "Mercado" numa descrição que cita "mercado" dá
 * {@code 1.0}; "Conta Corrente" numa descrição que só cita "conta" dá {@code 0.5}. Comparação
 * sem caixa e sem acento, porque o texto vem de gente digitando.
 *
 * <p><b>Desempate determinístico.</b> Empate de pontuação é decidido pelo nome da conta e, se o
 * nome também empatar (mesmo nome em moedas diferentes), pelo id comparado como UUID. A ordem
 * da lista de entrada <b>não</b> influencia o resultado — sem isso, dois clientes com a mesma
 * descrição receberiam contas diferentes conforme a ordem em que o banco devolveu as linhas.
 */
@Component
public class KeywordAccountSuggester implements AccountSuggester {

  @Override
  public Suggestion suggest(String description, List<Account> accounts) {
    Set<String> descriptionWords = wordsOf(description);
    if (descriptionWords.isEmpty() || accounts.isEmpty()) {
      return Suggestion.empty();
    }

    return accounts.stream()
            .map(account -> new Scored(account, score(account, descriptionWords)))
            .filter(scored -> scored.score() > 0.0)
            .sorted(Scored.BEST_FIRST)
            .map(scored -> new Suggestion(scored.account().id(), scored.score()))
            .findFirst()
            .orElseGet(Suggestion::empty);
  }

  /** Fração das palavras do nome da conta que aparece na descrição, em {@code [0,1]}. */
  private static double score(Account account, Set<String> descriptionWords) {
    Set<String> nameWords = wordsOf(account.name());
    if (nameWords.isEmpty()) {
      return 0.0;
    }

    long matches = nameWords.stream().filter(descriptionWords::contains).count();
    return (double) matches / nameWords.size();
  }

  /**
   * Palavras normalizadas: sem acento, minúsculas, sem pontuação, com duplicata removida.
   *
   * <p>A ordem importa: o acento é removido <b>antes</b> do {@code split}. Ao contrário, o
   * {@code \p{Alnum}} de Java não considera `á` alfanumérico e {@code "padária"} viraria
   * {@code ["pad", "ria"]} — duas palavras que não casam com nada.
   */
  private static Set<String> wordsOf(String text) {
    if (text == null || text.isBlank()) {
      return Set.of();
    }

    Set<String> words = new LinkedHashSet<>();
    for (String rawWord : stripAccents(text).toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
      if (!rawWord.isEmpty()) {
        words.add(rawWord);
      }
    }
    return words;
  }

  private static String stripAccents(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
  }

  private record Scored(Account account, double score) {

    /**
     * Maior pontuação primeiro; no empate, nome e depois id.
     *
     * <p>Os dois critérios são propriedades da conta, não da ordem de entrada, o que é o que
     * garante o determinismo. O id é comparado pela <b>representação textual</b>, e não como
     * {@link java.util.UUID}: {@code compareTo} de {@code UUID} é comparação <i>com sinal</i>
     * de dois {@code long}, então um id que começa com {@code 9} ordena antes de um que começa
     * com {@code 1}. Determinístico nos dois casos, mas o textual é o que alguém espera ao ler
     * "menor id" e é estável entre versões do JDK.
     */
    static final Comparator<Scored> BEST_FIRST = Comparator
            .comparingDouble(Scored::score).reversed()
            .thenComparing(scored -> scored.account().name())
            .thenComparing(scored -> scored.account().id().toString());
  }
}
