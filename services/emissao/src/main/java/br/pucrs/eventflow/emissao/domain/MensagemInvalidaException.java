package br.pucrs.eventflow.emissao.domain;

/**
 * A consumed message that can never be processed: not JSON, an unknown schema version or content
 * that breaks the contract. Retrying does not help, so it goes straight to the dead letter topic
 * (US-34, design D2).
 */
public class MensagemInvalidaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with what is wrong in the message. */
  public MensagemInvalidaException(String message) {
    super(message);
  }

  /** Creates the exception with what is wrong in the message and the parsing error. */
  public MensagemInvalidaException(String message, Throwable cause) {
    super(message, cause);
  }
}
