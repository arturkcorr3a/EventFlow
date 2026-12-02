package br.pucrs.eventflow.checkout.application;

/** Thrown when a payment is started for an order already AGUARDANDO (US-30). */
public class PagamentoEmAndamentoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a message for the log. */
  public PagamentoEmAndamentoException(String message) {
    super(message);
  }
}
