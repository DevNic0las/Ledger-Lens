package com.github.devnic0las.ledgerlens.ledger.domain;

import java.util.List;

/**
 * Uma página do extrato, com a posição para pedir a próxima.
 *
 * <p><b>Por que {@code nextCursor} é explícito em vez de o cliente calcular.</b> O cliente não
 * conhece a ordenação interna (nem deveria): se a chave virasse {@code occurredAt} e
 * {@code id} soltos no JSON de resposta, mudar a ordenação quebraria todo consumidor. Um
 * cursor opaco é o contrato que sobrevive a essa mudança.
 *
 * <p><b>Por que a página pode vir vazia com {@code nextCursor} nulo.</b> Numa lista por keyset
 * não existe "total": descobrir o total exigiria contar a tabela inteira, que é exatamente o
 * custo que a paginação existe para evitar. O fim é sinalizado por {@code nextCursor == null},
 * não por uma contagem.
 */
public record TransactionPage(List<Transaction> transactions, ListingCursor nextCursor) {

  public TransactionPage {
    transactions = List.copyOf(transactions);
  }

  public boolean hasMore() {
    return nextCursor != null;
  }
}
