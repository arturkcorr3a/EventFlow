package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Accumulated seat/spot occupancy for a single sector of an event. */
public record OcupacaoSetor(UUID setorId, String nome, int capacidade, int lugaresVendidos) {

  /** Validates sector identity and counters. */
  public OcupacaoSetor {
    if (setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required");
    }
    if (capacidade < 0 || lugaresVendidos < 0) {
      throw new TelemetriaInvalidaException("capacidade and lugaresVendidos must be non-negative");
    }
  }

  /** Ratio of sold places over sector capacity ({@code lugaresVendidos / capacidade}). */
  public BigDecimal taxaOcupacao() {
    if (capacidade <= 0) {
      return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    }
    return BigDecimal.valueOf(lugaresVendidos)
        .divide(BigDecimal.valueOf(capacidade), 4, RoundingMode.HALF_UP);
  }
}
