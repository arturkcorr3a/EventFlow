package br.pucrs.eventflow.iam.domain;

/** The role is not given or taken in the user management: only OPERADOR and ADMIN are (US-16). */
public class PapelNaoGerenciavelException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception for the role that was asked for. */
  public PapelNaoGerenciavelException(Papel papel) {
    super("Role " + papel + " is not managed by the Admin");
  }
}
