package br.pucrs.eventflow.iam.application;

/** The person already has an accreditation request, in any state. */
public class SolicitacaoExistenteException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public SolicitacaoExistenteException(String message) {
    super(message);
  }
}
