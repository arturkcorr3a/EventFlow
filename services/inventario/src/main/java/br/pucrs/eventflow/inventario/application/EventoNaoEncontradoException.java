package br.pucrs.eventflow.inventario.application;

/** The event does not exist or belongs to someone else; the two cases are deliberately alike. */
public class EventoNaoEncontradoException extends RuntimeException {

  /** Creates the exception. */
  public EventoNaoEncontradoException() {
    super("Event not found");
  }
}
