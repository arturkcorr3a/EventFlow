package br.pucrs.eventflow.emissao.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The content of the signed token of a ticket's QR Code (US-35): the ticket, its code, the event
 * and the instant of issue.
 */
public record ClaimsIngresso(UUID ingressoId, String codigo, UUID eventoId, Instant emitidoEm) {

  /** Requires every field. */
  public ClaimsIngresso {
    Objects.requireNonNull(ingressoId, "ingressoId");
    Objects.requireNonNull(codigo, "codigo");
    Objects.requireNonNull(eventoId, "eventoId");
    Objects.requireNonNull(emitidoEm, "emitidoEm");
  }
}
