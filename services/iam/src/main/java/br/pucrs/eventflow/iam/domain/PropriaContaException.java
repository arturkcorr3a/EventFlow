package br.pucrs.eventflow.iam.domain;

/** The Admin tried to take the ADMIN role from, or to block, their own account (US-16). */
public class PropriaContaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public PropriaContaException(String message) {
    super(message);
  }
}
