package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** The fields of an event are missing or inconsistent; carries the names of the invalid ones. */
public class EventoInvalidoException extends RuntimeException {

  private final List<String> campos;

  /** Creates the exception for the given invalid field names. */
  public EventoInvalidoException(List<String> campos) {
    super("Invalid event fields: " + String.join(", ", campos));
    this.campos = List.copyOf(campos);
  }

  /** Names of the invalid fields. */
  public List<String> campos() {
    return campos;
  }
}
