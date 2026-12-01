package br.pucrs.eventflow.inventario.application;

/**
 * The request is well formed but cannot be served by the event it names: event not on sale, or a
 * seat or sector of another event.
 */
public class ReservationRejectedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason of the rejection. */
  public ReservationRejectedException(String message) {
    super(message);
  }
}
