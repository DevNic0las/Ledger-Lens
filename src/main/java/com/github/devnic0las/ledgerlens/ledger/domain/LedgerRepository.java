package com.github.devnic0las.ledgerlens.ledger.domain;

import com.github.devnic0las.ledgerlens.ledger.domain.exception.IdempotencyConflictException;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Porta de persistência do ledger. Vive no domínio para que o domínio não conheça
 * banco, transação, Spring nem SQL. A implementação fica em infraestrutura.
 */
public interface LedgerRepository {

  /**
   * Grava a transação com todos os seus lançamentos de forma atômica.
   *
   * <p>A identidade da transação, para fins de idempotência, é a descrição mais o multiconjunto
   * de {@code (conta, direção, valor)}; ver {@link IdempotencyContent}.
   *
   * @return {@link PostResult#POSTED} quando gravou, {@link PostResult#DUPLICATE} quando
   *         já existia transação com a mesma {@code idempotencyKey} e o mesmo conteúdo, nada
   *         tendo sido alterado.
   * @throws IdempotencyConflictException quando a chave de idempotência já existe com
   *         conteúdo diferente do recebido.
   *         Se um lançamento falhar, nada é gravado e a exceção de infraestrutura sobe.
   */
  PostResult save(Transaction transaction);

  Optional<Transaction> findById(UUID id);

  Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

  /**
   * Uma página do extrato, das mais recentes para as mais antigas.
   *
   * <p><b>Ordenação:</b> {@code occurred_at DESC, id DESC}. O id é o desempate estável para
   * transações que compartilham o mesmo instante.
   *
   * <p><b>Contrato de {@code limit}:</b> o adaptador devolve no máximo {@code limit}
   * transações. {@code limit} deve ser positivo; valor fora disso é erro de programação do
   * chamador, não um pedido do cliente HTTP — a borda é quem valida e limita.
   *
   * <p><b>{@code nextCursor}:</b> aponta para a transação seguinte à última devolvida, ou é
   * {@code null} quando a página é a última. Devolver {@code null} é a única forma de dizer
   * "acabou": não há contagem total, de propósito — contar a tabela inteira anularia o ganho
   * de paginar.
   *
   * @param cursor posição inicial; use {@link ListingCursor#first()} para começar do topo
   * @param limit máximo de transações na página
   */
  TransactionPage list(ListingCursor cursor, int limit);

  /**
   * Uma página do extrato <b>de uma conta</b>: só as transações que têm lançamento nela.
   *
   * <p><b>Uma vez por transação, com todos os lançamentos.</b> Uma transferência entre duas
   * contas tem um lançamento em cada; no extrato de uma delas a transação aparece <b>uma</b>
   * vez, com os dois lançamentos. É o que um extrato bancário faz, e é também o que mantém o
   * keyset correto — uma linha por lançamento repetiria a mesma transação na página sem que o
   * cursor conseguisse distingui-las.
   *
   * <p><b>A conta não precisa existir para esta chamada.</b> A porta não valida existência;
   * quem traduz "conta inexistente" em erro de negócio é a camada de aplicação, que tem a
   * porta {@code AccountRepository}. Aqui, conta sem lançamento e conta inexistente devolvem
   * a mesma página vazia.
   *
   * <p>Ordenação e contrato de {@code limit} são os mesmos de {@link #list}.
   *
   * @param accountId conta cujo extrato se quer
   * @param cursor posição inicial; use {@link ListingCursor#first()} para começar do topo
   * @param limit máximo de transações na página
   */
  TransactionPage listByAccount(UUID accountId, ListingCursor cursor, int limit);

  /**
   * Saldo derivado dos lançamentos da conta, em centavos inteiros, respeitando o lado
   * normal do tipo de conta: {@code ASSET}/{@code EXPENSE} somam débito,
   * {@code LIABILITY}/{@code EQUITY}/{@code REVENUE} somam crédito.
   *
   * <p>Pode ser negativo: crédito maior que débito numa conta de ativo é um saldo
   * devedor/credor invertido, e o ledger não esconde isso.
   *
   * <p>Devolve {@link java.util.OptionalLong#empty()} quando a conta não existe, em vez de
   * lançar. Assim "não existe" é um valor explícito, e não um
   * {@link IllegalArgumentException} que qualquer falha técnica também usaria — o chamador
   * consegue distinguir ausência de bug.
   *
   * <p>Conta existente sem lançamentos devolve {@code OptionalLong.of(0)}, que é diferente de
   * conta inexistente.
   */
  java.util.OptionalLong balanceOf(UUID accountId);

  /**
   * Saldo de <b>várias</b> contas de uma vez, para a listagem de contas.
   *
   * <p><b>Uma query para o lote inteiro, não 1 + N.</b> A listagem mostra o saldo de cada item
   * da página; chamar {@link #balanceOf(UUID)} por conta faria a página de 50 custar 51 idas ao
   * banco. O adaptador resolve o lote numa agregação só e o teste de custo mede isso no
   * {@code DataSource}.
   *
   * <p><b>Mesmo cálculo de {@link #balanceOf(UUID)}.</b> A regra do lado normal do tipo de
   * conta ({@code ASSET}/{@code EXPENSE} somam débito; {@code LIABILITY}/{@code EQUITY}/
   * {@code REVENUE} somam crédito) não é reescrita de forma divergente: as duas operações
   * compartilham o mesmo SQL no adaptador, e a paridade com o domínio é provada por teste nos
   * cinco tipos.
   *
   * <p><b>Contrato do mapa:</b> traz uma entrada para cada conta existente pedida, com
   * {@code 0} quando não há lançamento. Ids que não existem ficam <b>fora</b> do mapa — a
   * ausência é explícita, como no {@code OptionalLong} vazio de {@link #balanceOf(UUID)}, e
   * não se confunde com saldo zero. Coleção vazia devolve mapa vazio sem ir ao banco.
   *
   * @param accountIds contas cujo saldo se quer; pode ser vazia
   * @return saldo em centavos por id de conta existente
   */
  Map<UUID, Long> balancesOf(Collection<UUID> accountIds);
}
