package br.pucrs.eventflow.checkout.application;

import java.util.UUID;

/** The reservation already has an order: one reservation, one order. */
public class PedidoJaExisteException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception for the reservation. */
  public PedidoJaExisteException(UUID reservaId) {
    super("reservation " + reservaId + " already has an order");
  }
}
