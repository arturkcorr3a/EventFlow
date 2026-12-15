package br.pucrs.eventflow.iam.domain;

/** The decision is not allowed in the current state of the accreditation request. */
public class TransicaoInvalidaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public TransicaoInvalidaException(String message) {
    super(message);
  }
}
