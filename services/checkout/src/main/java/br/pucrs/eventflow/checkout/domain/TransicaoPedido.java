package br.pucrs.eventflow.checkout.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One entry of the order history: a transition that was accepted, or one that was rejected and left
 * the order in {@code origem} (US-27, design D2).
 */
public record TransicaoPedido(
    UUID id,
    UUID pedidoId,
    EstadoPedido origem,
    EstadoPedido destino,
    boolean aceita,
    MotivoTransicao motivo,
    Instant ocorridoEm) {

  /** Requires every field. */
  public TransicaoPedido {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(pedidoId, "pedidoId");
    Objects.requireNonNull(origem, "origem");
    Objects.requireNonNull(destino, "destino");
    Objects.requireNonNull(motivo, "motivo");
    Objects.requireNonNull(ocorridoEm, "ocorridoEm");
  }
}
