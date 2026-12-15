package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** Single reserved place carried inside a {@code reservation.*} event. */
public record ItemReserva(UUID setorId, UUID loteId, UUID assentoId, BigDecimal precoUnitario) {

  /** Validates reserved item identifiers and unit price. */
  public ItemReserva {
    if (setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required");
    }
    if (loteId == null) {
      throw new TelemetriaInvalidaException("loteId is required");
    }
    if (precoUnitario == null || precoUnitario.signum() < 0) {
      throw new TelemetriaInvalidaException("precoUnitario must be non-negative");
    }
  }
}
