package br.pucrs.eventflow.iam.application;

/** Another accreditation request already has this CNPJ. */
public class CnpjDuplicadoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public CnpjDuplicadoException(String message) {
    super(message);
  }
}
