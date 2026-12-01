package br.pucrs.eventflow.iam.domain;

/** The CNPJ has the wrong size, characters outside letters and digits, or wrong check digits. */
public class CnpjInvalidoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public CnpjInvalidoException(String message) {
    super(message);
  }
}
