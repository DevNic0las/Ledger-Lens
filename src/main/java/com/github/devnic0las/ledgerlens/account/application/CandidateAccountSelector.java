package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Corta a lista de contas antes de ela virar prompt.
 *
 * <p><b>Por que existe.</b> A sugestão mandava {@code findAll()} inteiro ao provedor. Com o
 * fake era irrelevante; com o adaptador HTTP o custo é por token e cresce com a tabela. Esta
 * classe reduz o prompt sem mudar a porta: o provedor continua recebendo uma lista de contas,
 * só que menor e ordenada por relevância.
 *
 * <p><b>Filtro em memória, de propósito.</b> A regra é a mesma que um {@code WHERE} faria, mas
 * fica aqui para que trocá-la por query no banco seja substituir só esta classe. Quem chama não
 * sabe se o corte foi feito em SQL ou em Java.
 *
 * <p><b>Casamento por OU, com palavra inteira.</b> A conta é prioritária quando <i>qualquer</i>
 * palavra da descrição aparece no nome dela, nos dois lados normalizados (sem acento, minúsculo).
 * Palavras com menos de {@value #MIN_WORD_LENGTH} letras são ignoradas: {@code "de"}, {@code "do"}
 * e {@code "da"} casariam com quase qualquer nome e encheriam o topo da lista com ruído.
 *
 * <p><b>Nunca devolve menos que o limite por falta de casamento.</b> Sem casamento, a lista é
 * completada pelas demais contas em ordem determinística. Devolver zero transformaria "não
 * reconheci a descrição" em "não existe conta", que é uma resposta diferente e errada.
 *
 * <p><b>Ordem estável e independente da entrada.</b> Primeiro quem casou, depois as demais;
 * dentro de cada grupo, nome e id. O id é comparado como texto porque {@code UUID.compareTo}
 * é comparação com sinal de dois {@code long}: um id começando em {@code 9} ordenaria antes de
 * um começando em {@code 1}. Sem essa ordem, dois clientes com a mesma descrição receberiam
 * listas diferentes conforme o banco devolvesse as linhas.
 */
public class CandidateAccountSelector {

  /** Abaixo disto a palavra é ruído: "de", "do", "da", "no", "em". */
  static final int MIN_WORD_LENGTH = 3;

  private final int maxCandidates;

  public CandidateAccountSelector(int maxCandidates) {
    if (maxCandidates < 1) {
      throw new IllegalArgumentException("maxCandidates must be at least 1: " + maxCandidates);
    }
    this.maxCandidates = maxCandidates;
  }

  /**
   * @param description texto livre; em branco significa "sem casamento", e a lista é só ordenada
   * @param accounts todas as contas; pode ser vazia, nunca {@code null}
   * @return no máximo {@link #maxCandidates} contas, as que casaram primeiro. Lista imutável.
   */
  public List<Account> select(String description, List<Account> accounts) {
    if (accounts == null || accounts.isEmpty()) {
      return List.of();
    }

    Set<String> words = wordsOf(description);

    List<Account> matching = new ArrayList<>();
    List<Account> others = new ArrayList<>();
    for (Account account : accounts) {
      if (matches(account, words)) {
        matching.add(account);
      } else {
        others.add(account);
      }
    }

    matching.sort(BY_NAME_THEN_TEXTUAL_ID);
    others.sort(BY_NAME_THEN_TEXTUAL_ID);

    List<Account> selected = new ArrayList<>(Math.min(maxCandidates, accounts.size()));
    selected.addAll(matching);
    selected.addAll(others);
    return List.copyOf(selected.subList(0, Math.min(maxCandidates, selected.size())));
  }

  private static boolean matches(Account account, Set<String> descriptionWords) {
    if (descriptionWords.isEmpty()) {
      return false;
    }
    Set<String> accountWords = wordsOf(account.name());
    for (String word : descriptionWords) {
      if (accountWords.contains(word)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Palavras normalizadas: sem acento, minúsculas, sem pontuação, sem duplicata e sem as curtas.
   *
   * <p>A ordem importa: o acento sai <b>antes</b> do {@code split}. Ao contrário, o
   * {@code \p{Alnum}} do Java não considera {@code á} alfanumérico e {@code "padária"} vira
   * {@code ["pad", "ria"]}, duas palavras que não casam com nada. Exatamente esse bug apareceu
   * no {@code KeywordAccountSuggester}.
   */
  static Set<String> wordsOf(String text) {
    if (text == null || text.isBlank()) {
      return Set.of();
    }

    Set<String> words = new LinkedHashSet<>();
    String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT);
    for (String rawWord : normalized.split("[^a-z0-9]+")) {
      if (rawWord.length() >= MIN_WORD_LENGTH) {
        words.add(rawWord);
      }
    }
    return words;
  }

  private static final Comparator<Account> BY_NAME_THEN_TEXTUAL_ID =
          Comparator.comparing(Account::name)
                  .thenComparing(account -> account.id().toString());
}
