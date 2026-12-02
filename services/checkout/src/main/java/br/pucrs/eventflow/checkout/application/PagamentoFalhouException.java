package br.pucrs.eventflow.checkout.application;

/** Thrown when the payment gateway answered an error to the charge; nothing was charged (US-30). */
public class PagamentoFalhouException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a message for the log. */
  public PagamentoFalhouException(String message) {
    super(message);
  }
}
