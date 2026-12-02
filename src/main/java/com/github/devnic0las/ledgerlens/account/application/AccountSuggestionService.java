package com.github.devnic0las.ledgerlens.account.application;

import com.github.devnic0las.ledgerlens.account.domain.Account;
import com.github.devnic0las.ledgerlens.account.domain.AccountSuggester;
import com.github.devnic0las.ledgerlens.account.domain.Suggestion;
import com.github.devnic0las.ledgerlens.account.domain.exception.SuggestionProviderException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso de sugestão de conta para um lançamento.
 *
 * <p>O serviço é a camada que transforma uma saída de provedor em contrato confiável. Ele faz
 * três coisas que nenhum provedor deveria ter que fazer:
 *
 * <ol>
 *   <li><b>Não chamar o provedor sem candidatos.</b> Lista vazia de contas é sugestão vazia:
 *       não há o que sugerir e chamar um modelo remoto só gastaria tempo e dinheiro.</li>
 *   <li><b>Validar o {@code accountId} devolvido.</b> Modelos inventam ids. Um id que não está
 *       entre as contas entregues vira {@link Suggestion#empty()} com confiança <b>zero</b> —
 *       não com o valor original, que daria a um id falso a mesma credibilidade de um id
 *       verdadeiro. Devolver o id alucinado com 0.9 e deixar o cliente filtrar seria empurrar
 *       a checagem de integridade para fora do servidor.</li>
 *   <li><b>Aplicar o limiar.</b> Abaixo de {@link #MIN_CONFIDENCE} a sugestão existe mas o
 *       {@code accountId} não é revelado; o {@code confidence} calculado é mantido para que o
 *       cliente veja o quão perto chegou.</li>
 * </ol>
 *
 * <p><b>Não grava.</b> A leitura fica em {@link CandidateAccountReader}, que demarca a
 * transação; o provedor é chamado <b>depois</b> que ela fecha. Chamada remota não segura
 * conexão de banco, e a auto-invocação que anularia o {@code @Transactional} é evitada por
 * ser outro bean.
 */
@Service
public class AccountSuggestionService {

  /**
   * Confiança mínima para revelar o {@code accountId}. Valor único e nomeado: espalhar
   * {@code 0.5} pelo código faria o limiar mudar em um lugar e não nos outros. Abaixo dele a
   * sugestão continua sendo 200 — só não aponta conta.
   */
  public static final double MIN_CONFIDENCE = 0.5;

  private final CandidateAccountReader candidateAccountReader;
  private final CandidateAccountSelector candidateAccountSelector;
  private final AccountSuggester accountSuggester;

  public AccountSuggestionService(CandidateAccountReader candidateAccountReader,
                                  CandidateAccountSelector candidateAccountSelector,
                                  AccountSuggester accountSuggester) {
    this.candidateAccountReader = candidateAccountReader;
    this.candidateAccountSelector = candidateAccountSelector;
    this.accountSuggester = accountSuggester;
  }

  /**
   * @return sugestão nunca nula; vazia quando não há conta, quando o provedor não reconhece a
   *         descrição, quando o id devolvido não existe ou quando a confiança é baixa.
   * @throws SuggestionProviderException se o provedor falhar — a causa original é preservada e
   *         não é mascarada como sugestão vazia. "Não sei" e "o provedor caiu" são respostas
   *         diferentes: confundi-las esconderia uma falha de infraestrutura atrás de um 200.
   */
  public Suggestion suggest(String description) {
    List<Account> accounts = candidateAccountReader.read();

    if (accounts.isEmpty()) {
      return Suggestion.empty();
    }

    // O corte acontece antes do provedor: o prompt carrega no máximo max-candidates contas,
    // e é esta lista que a validação abaixo usa. Uma conta que existe mas ficou fora do corte
    // conta como id inventado, porque o provedor nunca a viu.
    List<Account> candidates = candidateAccountSelector.select(description, accounts);

    if (candidates.isEmpty()) {
      return Suggestion.empty();
    }

    Suggestion suggestion = askProvider(description, candidates);

    if (suggestion.accountId() == null) {
      return suggestion;
    }

    // Comparação contra exatamente as contas entregues ao provedor — as candidatas, já em
    // memória. Uma conta criada depois da leitura não entra por engano. Vale notar que a
    // leitura e a validação não são mais o mesmo instante (a transação fecha antes da chamada):
    // uma conta apagada nesse intervalo ainda seria sugerida, e o cliente receberia 404 ao
    // usá-la. É o custo aceito para não segurar conexão durante a espera do provedor.
    if (!knownIds(candidates).contains(suggestion.accountId())) {
      return Suggestion.empty();
    }

    return suggestion.confidence() < MIN_CONFIDENCE
            ? new Suggestion(null, suggestion.confidence())
            : suggestion;
  }

  /**
   * Traduz qualquer falha do adaptador em {@link SuggestionProviderException}. A porta é um
   * contrato de domínio: exigir que todo adaptador futuro lembre de embrulhar as próprias
   * exceções transformaria um detalhe de implementação em regra que a borda depende.
   */
  private Suggestion askProvider(String description, List<Account> accounts) {
    try {
      return accountSuggester.suggest(description, accounts);
    } catch (SuggestionProviderException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new SuggestionProviderException("Account suggestion provider failed", exception);
    }
  }

  private static Set<UUID> knownIds(List<Account> accounts) {
    return accounts.stream().map(Account::id).collect(Collectors.toSet());
  }
}
