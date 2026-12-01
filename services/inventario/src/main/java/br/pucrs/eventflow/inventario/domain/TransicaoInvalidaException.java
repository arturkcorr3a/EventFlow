package br.pucrs.eventflow.inventario.domain;

/** The requested operation is not allowed in the current state of the event. */
public class TransicaoInvalidaException extends RuntimeException {

  /** Creates the exception for an operation refused in the given state. */
  public TransicaoInvalidaException(String operacao, EstadoEvento atual) {
    super("Cannot " + operacao + " an event in state " + atual);
  }
}
