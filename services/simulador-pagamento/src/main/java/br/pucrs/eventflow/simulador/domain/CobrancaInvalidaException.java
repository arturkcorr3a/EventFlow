package br.pucrs.eventflow.simulador.domain;

import java.util.List;

/** Thrown when a charge request has invalid fields; no charge is created. */
public class CobrancaInvalidaException extends RuntimeException {

  private final List<String> campos;

  /** Creates the exception naming the invalid fields. */
  public CobrancaInvalidaException(List<String> campos) {
    super("Invalid charge fields: " + String.join(", ", campos));
    this.campos = List.copyOf(campos);
  }

  /** Names of the invalid fields, as in the request. */
  public List<String> campos() {
    return campos;
  }
}
