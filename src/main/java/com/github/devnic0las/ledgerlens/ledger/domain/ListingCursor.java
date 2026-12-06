package com.github.devnic0las.ledgerlens.ledger.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Posição no extrato, para paginação por keyset.
 *
 * <p><b>Por que keyset e não {@code OFFSET}.</b> O extrato é ordenado por
 * {@code occurred_at DESC, id DESC}, e novas transações entram sempre no início. Com
 * {@code OFFSET}, uma inserção entre duas páginas desloca a janela: o cliente vê o mesmo item
 * duas vezes ou perde um. O keyset continua exatamente de onde parou, porque a posição é
 * ancorada em valores, não em contagem.
 *
 * <p><b>Por que a dupla e não só {@code occurred_at}.</b> Dois lançamentos podem compartilhar o
 * mesmo microssegundo — o microssegundo é a precisão do {@code TIMESTAMPTZ}. Ancorar só no
 * instante tornaria a fronteira ambígua e poderia repetir ou pular justamente a linha do
 * empate. O {@code id} desempata de forma total.
 *
 * <p><b>Por que não é uma {@link Transaction}.</b> Uma posição não tem lançamentos nem
 * descrição, e o construtor de {@code Transaction} exige no mínimo dois lançamentos válidos.
 * Reaproveitá-la obrigaria a inventar dados para representar algo que não é uma transação.
 *
 * @param occurredAt instante da transação na fronteira; {@code null} significa "do início"
 * @param id id da transação na fronteira; {@code null} junto com {@code occurredAt} nulo
 */
public record ListingCursor(Instant occurredAt, UUID id) {

  public ListingCursor {
    // Os dois juntos ou nenhum dos dois: só o instante não identifica a linha do empate, e só
    // o id não ordena. Um meio-cursor é erro de programação, não um estado representável.
    if ((occurredAt == null) != (id == null)) {
      throw new IllegalArgumentException(
              "Cursor requires both occurredAt and id, or neither");
    }
  }

  /** Posição inicial: a página começa na transação mais recente. */
  public static ListingCursor first() {
    return new ListingCursor(null, null);
  }

  public boolean isFirst() {
    return occurredAt == null;
  }
}
