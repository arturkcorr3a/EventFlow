package br.pucrs.eventflow.checkout.application;

/** The reservation named by the request belongs to another user. */
public class ReservaDeOutroUsuarioException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a description for the logs. */
  public ReservaDeOutroUsuarioException(String detail) {
    super("reservation belongs to another user: " + detail);
  }

  /** Creates the exception with a description for the logs and its cause. */
  public ReservaDeOutroUsuarioException(String detail, Throwable cause) {
    super("reservation belongs to another user: " + detail, cause);
  }
}
