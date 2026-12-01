package br.pucrs.eventflow.emissao.application;

/**
 * A seat of the order already has a ticket of another order (US-34, design D4). The order issues no
 * ticket, and retrying does not help, so the message goes straight to the dead letter topic.
 */
public class AssentoJaEmitidoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the storage error that revealed it. */
  public AssentoJaEmitidoException(String message, Throwable cause) {
    super(message, cause);
  }
}
