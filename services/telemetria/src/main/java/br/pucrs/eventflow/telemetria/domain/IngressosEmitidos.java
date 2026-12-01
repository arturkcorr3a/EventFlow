package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Domain projection of {@code ticket.issued} from {@code emissao.ingressos}. */
public record IngressosEmitidos(
    UUID pedidoId,
    UUID eventoId,
    UUID clienteId,
    Instant emitidoEm,
    List<ItemIngressoEmitido> ingressos) {

  /** Validates issued tickets event fields. */
  public IngressosEmitidos {
    if (pedidoId == null) {
      throw new TelemetriaInvalidaException("pedidoId is required");
    }
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (clienteId == null) {
      throw new TelemetriaInvalidaException("clienteId is required");
    }
    if (emitidoEm == null) {
      throw new TelemetriaInvalidaException("emitidoEm is required");
    }
    if (ingressos == null || ingressos.isEmpty()) {
      throw new TelemetriaInvalidaException("ingressos must not be empty");
    }
    for (ItemIngressoEmitido item : ingressos) {
      if (item == null) {
        throw new TelemetriaInvalidaException("ingressos must not contain null items");
      }
    }
    ingressos = List.copyOf(ingressos);
  }
}
