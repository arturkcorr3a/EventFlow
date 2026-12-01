package br.pucrs.eventflow.inventario.domain;

import java.util.Objects;
import java.util.UUID;

/** A seat of a numbered sector, with the sector and event it belongs to. */
public record Assento(UUID id, UUID setorId, UUID eventoId, EstadoAssento estado) {

  /** Requires every field. */
  public Assento {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(setorId, "setorId");
    Objects.requireNonNull(eventoId, "eventoId");
    Objects.requireNonNull(estado, "estado");
  }

  /** Whether the seat can be reserved. */
  public boolean isFree() {
    return estado == EstadoAssento.LIVRE;
  }
}
