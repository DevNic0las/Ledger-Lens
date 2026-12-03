package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.ledger.domain.TransactionPage;

import java.util.List;
import java.util.function.Function;

/**
 * Corpo de {@code GET /transactions}.
 *
 * <p><b>{@code nextCursor} nulo é omitido do JSON.</b> Assim o cliente distingue "acabou" (campo
 * ausente) de "continua" (campo presente) sem comparar com {@code null}. Não há {@code total}
 * de propósito — ver o javadoc do endpoint.
 */
record TransactionPageResponse(List<TransactionResponse> items, String nextCursor) {

  static TransactionPageResponse of(TransactionPage page,
                                    Function<com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor, String> encodeCursor) {
    return new TransactionPageResponse(
            page.transactions().stream().map(TransactionResponse::of).toList(),
            page.hasMore() ? encodeCursor.apply(page.nextCursor()) : null);
  }
}
