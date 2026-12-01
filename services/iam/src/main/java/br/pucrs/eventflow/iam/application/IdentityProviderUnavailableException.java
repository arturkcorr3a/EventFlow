package br.pucrs.eventflow.iam.application;

/** The identity provider could not be reached or failed; the request may be retried later. */
public class IdentityProviderUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason and its cause, for the logs. */
  public IdentityProviderUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
