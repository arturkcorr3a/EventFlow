package br.pucrs.eventflow.inventario.domain;

/** A reservation request that is malformed regardless of the state of the inventory. */
public class InvalidReservationRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason of the rejection. */
  public InvalidReservationRequestException(String message) {
    super(message);
  }
}
