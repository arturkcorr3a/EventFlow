package br.pucrs.eventflow.inventario.application;

import java.util.UUID;

/** The reservation named by the request does not exist. */
public class ReservaNaoEncontradaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception for the missing reservation. */
  public ReservaNaoEncontradaException(UUID reservaId) {
    super("reservation " + reservaId + " not found");
  }
}
