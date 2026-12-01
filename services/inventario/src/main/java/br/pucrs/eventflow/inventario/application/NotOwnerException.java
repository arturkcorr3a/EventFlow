package br.pucrs.eventflow.inventario.application;

/** The authenticated user is not the owner of the reservation. */
public class NotOwnerException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception. */
  public NotOwnerException() {
    super("the reservation belongs to another user");
  }
}
