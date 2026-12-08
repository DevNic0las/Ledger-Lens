package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;

/**
 * Conta com o saldo derivado, para a listagem de contas.
 *
 * <p><b>Por que não um campo em {@link Account}.</b> Saldo não é atributo da conta: ele é
 * derivado dos lançamentos a cada leitura, e guardá-lo no agregado sugeriria que ele é
 * persistido. Este record é um <b>read model</b> da camada de aplicação — vive junto do caso
 * de uso que o monta, não no domínio.
 *
 * <p><b>Por que o saldo é {@code long} e não {@code OptionalLong}.</b> A operação de leitura
 * em lote só devolve entrada para conta existente; a página é montada a partir de contas que
 * vieram do banco, então "conta existe" já está garantido. Conta existente sem lançamento vale
 * {@code 0}, que é diferente de "não existe".
 *
 * <p>É o único lugar em que a conta e o saldo andam juntos. {@code GET /accounts/{id}} e
 * {@code POST /accounts} continuam expondo só os atributos da conta.
 */
public record AccountWithBalance(Account account, long balanceCents) {
}
