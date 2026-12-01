package br.pucrs.eventflow.inventario.domain;

import java.util.UUID;

/**
 * The reservation is no longer open: it is in a final state (EXPIRADA, CANCELADA), already paid
 * (CONFIRMADA) or past its deadline.
 */
public class ReservaEncerradaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception for the reservation and the state it is in. */
  public ReservaEncerradaException(UUID reservaId, EstadoReserva estado) {
    super("reservation " + reservaId + " is not open (" + estado + ")");
  }
}
