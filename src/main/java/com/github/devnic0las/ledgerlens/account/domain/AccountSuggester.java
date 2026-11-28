package com.github.devnic0las.ledgerlens.account.domain;

import java.util.List;

/**
 * Porta de sugestão de conta: dado o texto de uma transação, aponta para qual conta existente
 * ela provavelmente pertence.
 *
 * <p>Vive no domínio, como {@link AccountRepository}, para que a camada de aplicação dependa de
 * um contrato e não de um provedor. O adaptador — hoje {@code KeywordAccountSuggester}, amanhã
 * um modelo de verdade — fica em infraestrutura.
 *
 * <p><b>Nenhuma implementação pode gravar.</b> O contrato é de leitura: devolver uma sugestão
 * não cria, não altera e não apaga conta.
 *
 * <p>As contas são passadas prontas ao provedor, e não consultadas por ele, por dois motivos:
 * o adaptador não precisa de {@link AccountRepository} (o que o impediria de ser trocado por um
 * modelo remoto sem banco) e a aplicação valida o {@code accountId} devolvido contra exatamente
 * a mesma lista que entregou — sem janela entre consultar e validar.
 */
public interface AccountSuggester {

  /**
   * @param description texto livre da transação; nunca {@code null}
   * @param accounts contas existentes candidatas; pode ser vazia, nunca {@code null}
   * @return sugestão com {@code accountId} nulo quando não há candidato. Nunca {@code null}.
   * @throws com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException
   *         quando o provedor falha e é ele quem decide lançar; a porta também aceita falhas
   *         cruas, que a aplicação traduz. Distinguir as duas importa porque 502 é reservado
   *         para falha do provedor, não para bug do projeto.
   */
  Suggestion suggest(String description, List<Account> accounts);
}
