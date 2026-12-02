package br.pucrs.eventflow.checkout.application;

/** The Inventário did not answer, or answered with an error, so the order cannot be created now. */
public class InventarioIndisponivelException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a description for the logs. */
  public InventarioIndisponivelException(String detail) {
    super("inventory unavailable: " + detail);
  }

  /** Creates the exception with a description for the logs and its cause. */
  public InventarioIndisponivelException(String detail, Throwable cause) {
    super("inventory unavailable: " + detail, cause);
  }
}
