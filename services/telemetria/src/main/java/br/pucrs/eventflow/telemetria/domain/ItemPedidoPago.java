package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** Paid item inside an {@code order.paid} event. */
public record ItemPedidoPago(
    UUID itemPedidoId,
    UUID setorId,
    String setorNome,
    UUID assentoId,
    String assentoRotulo,
    BigDecimal precoUnitario) {

  /** Validates paid order item fields. */
  public ItemPedidoPago {
    if (itemPedidoId == null) {
      throw new TelemetriaInvalidaException("itemPedidoId is required");
    }
    if (setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required");
    }
    if (setorNome == null || setorNome.isBlank()) {
      throw new TelemetriaInvalidaException("setorNome is required");
    }
    setorNome = setorNome.trim();
    if (precoUnitario == null || precoUnitario.signum() < 0) {
      throw new TelemetriaInvalidaException("precoUnitario must be non-negative");
    }
  }
}
