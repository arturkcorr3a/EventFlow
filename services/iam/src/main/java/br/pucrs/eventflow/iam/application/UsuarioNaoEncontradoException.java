package br.pucrs.eventflow.iam.application;

/** No account of the identity provider has the given id (US-16). */
public class UsuarioNaoEncontradoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public UsuarioNaoEncontradoException(String message) {
    super(message);
  }
}
