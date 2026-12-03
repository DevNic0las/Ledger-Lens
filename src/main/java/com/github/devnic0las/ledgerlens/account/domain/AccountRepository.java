package com.github.devnic0las.ledgerlens.account.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Porta de persistência de contas. Vive no domínio para que o domínio não conheça JDBC nem
 * Spring; o adaptador fica em infraestrutura.
 */
public interface AccountRepository {

  /**
   * Grava uma conta nova.
   *
   * @throws com.github.devnic0las.ledgerlens.account.domain.exception.AccountAlreadyExistsException
   *         se já existir conta com o mesmo {@code (name, currency)}.
   */
  void save(Account account);

  Map<UUID, Account> findAllByIds(Set<UUID> ids);

  Optional<Account> findById(UUID id);

  /**
   * Todas as contas, em ordem de {@code name, currency} — a mesma da constraint de unicidade,
   * e não a ordem de inserção no banco (não há coluna de data de criação).
   *
   * <p>Mantido para os casos de uso que precisam da lista completa (a sugestão de conta
   * seleciona candidatas a partir dela). Para a borda HTTP, use {@link #findPage}.
   */
  List<Account> findAll();

  /**
   * Uma página de contas em ordem de {@code name, currency}, com o total da tabela.
   *
   * <p><b>{@code offset} e não keyset:</b> a tabela de contas é pequena e muda raramente, então
   * uma conta criada no meio da navegação desloca a janela por um item — aceitável. O extrato,
   * que recebe transação o tempo todo, usa keyset por esse exato motivo.
   *
   * @param offset quantas contas pular; negativo é erro do chamador
   * @param limit máximo de contas na página; deve ser positivo
   */
  AccountPage findPage(int offset, int limit);

}
