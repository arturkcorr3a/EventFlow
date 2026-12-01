package br.pucrs.eventflow.inventario.domain;

import java.util.Set;

/** Life-cycle state of an event; {@code ENCERRADO} and {@code CANCELADO} are final. */
public enum EstadoEvento {
  RASCUNHO,
  PUBLICADO,
  ENCERRADO,
  CANCELADO;

  /** Whether the state machine allows moving from this state to {@code destino}. */
  public boolean podeIrPara(EstadoEvento destino) {
    return allowedFrom().contains(destino);
  }

  private Set<EstadoEvento> allowedFrom() {
    return switch (this) {
      case RASCUNHO -> Set.of(PUBLICADO, CANCELADO);
      case PUBLICADO -> Set.of(ENCERRADO, CANCELADO);
      case ENCERRADO, CANCELADO -> Set.of();
    };
  }
}
