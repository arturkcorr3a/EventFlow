package br.pucrs.eventflow.telemetria.domain;

import java.util.UUID;

/** Summary of an event owned by an Organizador for the dashboard selector (US-43.1). */
public record EventoResumo(UUID eventoId, String nome) {

  /** Validates event identifier and name. */
  public EventoResumo {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (nome == null || nome.isBlank()) {
      throw new TelemetriaInvalidaException("nome is required");
    }
  }
}
