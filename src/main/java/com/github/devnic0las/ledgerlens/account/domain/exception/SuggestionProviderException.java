package com.github.devnic0las.ledgerlens.account.domain.exception;

/**
 * O provedor de sugestão falhou: caiu, estourou o tempo ou devolveu algo que ele mesmo não
 * conseguiu produzir. É a única condição que a borda traduz em {@code 502 Bad Gateway}.
 *
 * <p>Distinguir esta exceção de um bug do projeto é o ponto de existir: {@code 500} continua
 * significando "nós quebramos" e {@code 502} significa "o serviço do qual dependemos quebrou".
 * Sem esta classe, "502 reservado para falha do provedor" seria só comentário — nenhum teste
 * conseguiria forçá-lo sem uma classe própria para lançar.
 *
 * <p>A causa original é sempre preservada para o log; ela <b>nunca</b> vai para o corpo da
 * resposta.
 */
public class SuggestionProviderException extends RuntimeException {

  public SuggestionProviderException(String message, Throwable cause) {
    super(message, cause);
  }
}
