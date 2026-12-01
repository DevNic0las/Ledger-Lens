package com.github.devnic0las.ledgerlens.account.domain;

import java.util.UUID;

/**
 * Resultado de uma sugestão de conta para um lançamento.
 *
 * <p>{@code confidence} é <b>probabilidade</b>, não dinheiro: por isso é {@code double} limitado
 * a {@code [0,1]}. Todo valor monetário do projeto continua sendo {@code long} de centavos —
 * esta é a única exceção documentada, e ela não representa quantia alguma.
 *
 * <p>{@code accountId} é opcional de propósito: sugestão sem conta é um resultado legítimo
 * ("não sei dizer"), não um erro. Quem decide quando a confiança é suficiente é a camada
 * {@code application}, não o provedor — o provedor só informa o quanto acredita.
 *
 * <p>A validação mora no construtor pelo mesmo motivo d' {@link Account}: sugestão inválida não
 * pode existir por nenhum caminho, venha ela de um fake ou de um modelo real.
 */
public record Suggestion(UUID accountId, double confidence) {

  public Suggestion {
    // NaN passa por qualquer comparação ingênua, por isso é recusado explicitamente.
    if (Double.isNaN(confidence) || confidence < 0.0 || confidence > 1.0) {
      throw new IllegalArgumentException("Suggestion confidence must be within [0,1]: " + confidence);
    }
  }

  /** Nada a sugerir: sem conta e com confiança zero. */
  public static Suggestion empty() {
    return new Suggestion(null, 0.0);
  }
}
