package br.pucrs.eventflow.checkout.application;

/** Thrown when a payment is started for an order already PAGO or EXPIRADO (US-30). */
public class PedidoEncerradoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a message for the log. */
  public PedidoEncerradoException(String message) {
    super(message);
  }
}
