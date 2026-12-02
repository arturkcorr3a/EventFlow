package br.pucrs.eventflow.checkout.application;

/** Thrown when too little is left before the deadline of the order to start a payment (US-30). */
public class PrazoPagamentoEncerradoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a message for the log. */
  public PrazoPagamentoEncerradoException(String message) {
    super(message);
  }
}
