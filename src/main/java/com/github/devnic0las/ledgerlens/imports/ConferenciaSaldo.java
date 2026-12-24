package com.github.devnic0las.ledgerlens.imports;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Confere os saldos extraídos contra as movimentações.
 *
 * <p>Quando toda linha tem saldo, cada linha é comparada com o saldo da linha anterior mais ou
 * menos o valor, e volta a lista das linhas que não fecham. Se alguma linha não tiver saldo, a
 * conferência cai para a soma das movimentações e compara com {@code saldoInicial} e
 * {@code saldoFinal} quando informados; nesse modo, uma divergência devolve todas as linhas,
 * porque não há saldo por linha para apontar uma só.
 */
public final class ConferenciaSaldo {

    public List<ExtractedLine> linhasQueNaoBatem(List<ExtractedLine> linhas) {
        return linhasQueNaoBatem(linhas, null, null);
    }

    public List<ExtractedLine> linhasQueNaoBatem(
            List<ExtractedLine> linhas, BigDecimal saldoInicial) {
        return linhasQueNaoBatem(linhas, saldoInicial, null);
    }

    public List<ExtractedLine> linhasQueNaoBatem(
            List<ExtractedLine> linhas, BigDecimal saldoInicial, BigDecimal saldoFinal) {
        List<Integer> indices = indicesQueNaoBatem(linhas, saldoInicial, saldoFinal);
        List<ExtractedLine> divergentes = new ArrayList<>(indices.size());
        for (int indice : indices) {
            divergentes.add(linhas.get(indice));
        }
        return List.copyOf(divergentes);
    }

    /**
     * Índices (base zero) das linhas que não fecham. Quando o saldo de uma linha diverge, o
     * saldo dela continua sendo a referência para a próxima, como no extrato bancário.
     */
    public List<Integer> indicesQueNaoBatem(
            List<ExtractedLine> linhas, BigDecimal saldoInicial, BigDecimal saldoFinal) {
        if (linhas == null || linhas.isEmpty()) {
            return List.of();
        }

        boolean todasTemSaldo = linhas.stream().allMatch(linha -> linha.saldo() != null);
        if (todasTemSaldo) {
            return conferirPorSaldo(linhas, saldoInicial);
        }
        return conferirPorSoma(linhas, saldoInicial, saldoFinal);
    }

    private List<Integer> conferirPorSaldo(List<ExtractedLine> linhas, BigDecimal saldoInicial) {
        List<Integer> divergentes = new ArrayList<>();
        BigDecimal saldoAnterior = saldoInicial;
        for (int i = 0; i < linhas.size(); i++) {
            ExtractedLine linha = linhas.get(i);
            if (saldoAnterior != null) {
                BigDecimal esperado = linha.type() == ExtractedLine.TypeMovement.ENTRY
                        ? saldoAnterior.add(linha.value())
                        : saldoAnterior.subtract(linha.value());
                if (esperado.compareTo(linha.saldo()) != 0) {
                    divergentes.add(i);
                }
            }
            saldoAnterior = linha.saldo();
        }
        return List.copyOf(divergentes);
    }

    private List<Integer> conferirPorSoma(
            List<ExtractedLine> linhas, BigDecimal saldoInicial, BigDecimal saldoFinal) {
        if (saldoFinal == null) {
            return List.of();
        }
        BigDecimal soma = BigDecimal.ZERO;
        for (ExtractedLine linha : linhas) {
            soma = linha.type() == ExtractedLine.TypeMovement.ENTRY
                    ? soma.add(linha.value())
                    : soma.subtract(linha.value());
        }
        BigDecimal inicial = saldoInicial == null ? BigDecimal.ZERO : saldoInicial;
        if (inicial.add(soma).compareTo(saldoFinal) == 0) {
            return List.of();
        }
        List<Integer> todos = new ArrayList<>(linhas.size());
        for (int i = 0; i < linhas.size(); i++) {
            todos.add(i);
        }
        return List.copyOf(todos);
    }
}
