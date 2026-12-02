package br.pucrs.eventflow.checkout.application;

/** The reservation named by the request does not exist in the Inventário. */
public class ReservaNaoEncontradaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a description for the logs. */
  public ReservaNaoEncontradaException(String detail) {
    super("reservation not found: " + detail);
  }

  /** Creates the exception with a description for the logs and its cause. */
  public ReservaNaoEncontradaException(String detail, Throwable cause) {
    super("reservation not found: " + detail, cause);
  }
}
