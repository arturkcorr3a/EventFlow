package br.pucrs.eventflow.inventario.domain;

/** State of a temporary reservation. EXPIRADA and CANCELADA are final. */
public enum EstadoReserva {
  ATIVA,
  CONFIRMADA,
  EXPIRADA,
  CANCELADA
}
