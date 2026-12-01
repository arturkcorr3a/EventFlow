package br.pucrs.eventflow.iam.application;

/** There is no accreditation request with the given id, or the person has none. */
public class SolicitacaoNaoEncontradaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public SolicitacaoNaoEncontradaException(String message) {
    super(message);
  }
}
