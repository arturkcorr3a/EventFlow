package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Domain projection of {@code order.paid} from {@code checkout.pedidos}. */
public record PedidoPago(
    UUID pedidoId,
    UUID reservaId,
    UUID eventoId,
    UUID clienteId,
    BigDecimal valorTotal,
    Instant pagoEm,
    List<ItemPedidoPago> itens) {

  /** Validates paid order totals and items. */
  public PedidoPago {
    if (pedidoId == null) {
      throw new TelemetriaInvalidaException("pedidoId is required");
    }
    if (reservaId == null) {
      throw new TelemetriaInvalidaException("reservaId is required");
    }
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (clienteId == null) {
      throw new TelemetriaInvalidaException("clienteId is required");
    }
    if (valorTotal == null || valorTotal.signum() < 0) {
      throw new TelemetriaInvalidaException("valorTotal must be non-negative");
    }
    if (pagoEm == null) {
      throw new TelemetriaInvalidaException("pagoEm is required");
    }
    if (itens == null || itens.isEmpty()) {
      throw new TelemetriaInvalidaException("itens must not be empty");
    }
    for (ItemPedidoPago item : itens) {
      if (item == null) {
        throw new TelemetriaInvalidaException("itens must not contain null items");
      }
    }
    itens = List.copyOf(itens);
  }
}
