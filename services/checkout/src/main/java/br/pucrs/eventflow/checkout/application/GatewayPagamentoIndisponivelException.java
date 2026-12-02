package br.pucrs.eventflow.checkout.application;

/**
 * Thrown when the charge cannot reach the payment gateway: circuit open or connection refused
 * (US-30).
 */
public class GatewayPagamentoIndisponivelException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a message for the log. */
  public GatewayPagamentoIndisponivelException(String message) {
    super(message);
  }
}
