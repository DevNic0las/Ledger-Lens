package com.github.devnic0las.ledgerlens.imports;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ExtractedLine(
        LocalDate data,
        String description,
        BigDecimal value,
        TypeMovement type,
        BigDecimal saldo
) {

  public enum TypeMovement {
    ENTRY,
    EXIT
  }


}
