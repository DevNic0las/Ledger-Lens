package com.github.devnic0las.ledgerlens.imports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Corpo de resposta de {@code POST /imports}. É um DTO próprio: a linha extraída não é exposta
 * diretamente.
 */
public record ImportacaoResponse(List<Line> lines, List<Warning> warnings) {

    public record Line(
            LocalDate date,
            String description,
            BigDecimal amount,
            String type,
            BigDecimal balance
    ) {

        static Line of(ExtractedLine linha) {
            return new Line(
                    linha.data(),
                    linha.description(),
                    linha.value(),
                    linha.type() == ExtractedLine.TypeMovement.ENTRY ? "INCOME" : "EXPENSE",
                    linha.saldo());
        }
    }

    public record Warning(int index, String message) {
    }
}
