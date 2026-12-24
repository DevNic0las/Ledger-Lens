package com.github.devnic0las.ledgerlens.imports;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConferenciaSaldoTest {

    private final ConferenciaSaldo conferencia = new ConferenciaSaldo();

    @Test
    void devolveLinhasQueNaoFechamSaldo() {
        ExtractedLine primeira = new ExtractedLine(
                LocalDate.of(2026, 2, 1), "Entrada", new BigDecimal("100.00"),
                ExtractedLine.TypeMovement.ENTRY, new BigDecimal("1100.00"));
        ExtractedLine segunda = new ExtractedLine(
                LocalDate.of(2026, 2, 2), "Saida", new BigDecimal("50.00"),
                ExtractedLine.TypeMovement.EXIT, new BigDecimal("1000.00"));

        List<ExtractedLine> divergentes = conferencia.linhasQueNaoBatem(
                List.of(primeira, segunda), new BigDecimal("1000.00"));

        assertEquals(List.of(segunda), divergentes);
    }

    @Test
    void naoDevolveLinhasQuandoSaldoFecha() {
        ExtractedLine primeira = new ExtractedLine(
                LocalDate.of(2026, 2, 1), "Entrada", new BigDecimal("100.00"),
                ExtractedLine.TypeMovement.ENTRY, new BigDecimal("1100.00"));
        ExtractedLine segunda = new ExtractedLine(
                LocalDate.of(2026, 2, 2), "Saida", new BigDecimal("50.00"),
                ExtractedLine.TypeMovement.EXIT, new BigDecimal("1050.00"));

        assertTrue(conferencia.linhasQueNaoBatem(
                List.of(primeira, segunda), new BigDecimal("1000.00")).isEmpty());
    }

    @Test
    void devolveIndicesDasLinhasQueNaoFecham() {
        ExtractedLine primeira = new ExtractedLine(
                LocalDate.of(2026, 2, 1), "Entrada", new BigDecimal("100.00"),
                ExtractedLine.TypeMovement.ENTRY, new BigDecimal("1100.00"));
        ExtractedLine segunda = new ExtractedLine(
                LocalDate.of(2026, 2, 2), "Saida", new BigDecimal("50.00"),
                ExtractedLine.TypeMovement.EXIT, new BigDecimal("1000.00"));

        List<Integer> indices = conferencia.indicesQueNaoBatem(
                List.of(primeira, segunda), new BigDecimal("1000.00"), null);

        assertEquals(List.of(1), indices);
    }

    @Test
    void semSaldoDevolveTodosOsIndicesQuandoASomaNaoFecha() {
        List<ExtractedLine> linhas = List.of(
                new ExtractedLine(LocalDate.of(2026, 2, 1), "Entrada", new BigDecimal("100.00"),
                        ExtractedLine.TypeMovement.ENTRY, null),
                new ExtractedLine(LocalDate.of(2026, 2, 2), "Saida", new BigDecimal("50.00"),
                        ExtractedLine.TypeMovement.EXIT, null));

        assertEquals(List.of(0, 1), conferencia.indicesQueNaoBatem(
                linhas, new BigDecimal("1000.00"), new BigDecimal("1000.00")));
        assertTrue(conferencia.indicesQueNaoBatem(
                linhas, new BigDecimal("1000.00"), new BigDecimal("1050.00")).isEmpty());
    }

    @Test
    void conferePelaSomaQuandoFaltaSaldo() {
        List<ExtractedLine> linhas = List.of(
                new ExtractedLine(LocalDate.of(2026, 2, 1), "Entrada", new BigDecimal("100.00"),
                        ExtractedLine.TypeMovement.ENTRY, null),
                new ExtractedLine(LocalDate.of(2026, 2, 2), "Saida", new BigDecimal("50.00"),
                        ExtractedLine.TypeMovement.EXIT, null));

        assertTrue(conferencia.linhasQueNaoBatem(
                linhas, new BigDecimal("1000.00"), new BigDecimal("1050.00")).isEmpty());
        assertEquals(linhas, conferencia.linhasQueNaoBatem(
                linhas, new BigDecimal("1000.00"), new BigDecimal("1000.00")));
        assertTrue(conferencia.linhasQueNaoBatem(linhas).isEmpty());
    }
}
