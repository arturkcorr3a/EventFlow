package br.pucrs.eventflow.inventario.domain;

import java.util.Objects;
import java.util.UUID;

/** A sector of the map of an event. */
public record Setor(UUID id, UUID eventoId, TipoSetor tipo) {

  /** Requires every field. */
  public Setor {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(eventoId, "eventoId");
    Objects.requireNonNull(tipo, "tipo");
  }
}
