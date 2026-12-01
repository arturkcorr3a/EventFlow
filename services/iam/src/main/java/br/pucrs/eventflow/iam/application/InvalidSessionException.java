package br.pucrs.eventflow.iam.application;

/**
 * The session does not exist, expired or was revoked, or the identity provider refused the code or
 * refresh token. The SPA must log in again.
 */
public class InvalidSessionException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with the reason, for the logs. */
  public InvalidSessionException(String message) {
    super(message);
  }
}
