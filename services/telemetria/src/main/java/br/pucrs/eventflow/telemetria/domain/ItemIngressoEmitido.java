package br.pucrs.eventflow.telemetria.domain;

import java.util.UUID;

/** Single issued ticket inside {@code ticket.issued}. */
public record ItemIngressoEmitido(
    UUID ingressoId, UUID itemPedidoId, UUID setorId, UUID assentoId, String codigo) {

  /** Validates issued ticket identifiers and code. */
  public ItemIngressoEmitido {
    if (ingressoId == null) {
      throw new TelemetriaInvalidaException("ingressoId is required");
    }
    if (itemPedidoId == null) {
      throw new TelemetriaInvalidaException("itemPedidoId is required");
    }
    if (setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required");
    }
    if (codigo == null || codigo.isBlank()) {
      throw new TelemetriaInvalidaException("codigo is required");
    }
    codigo = codigo.trim();
  }
}
