package br.pucrs.eventflow.simulador.domain;

import java.util.List;

/** Thrown when a simulator configuration has invalid fields; nothing is changed. */
public class ConfiguracaoInvalidaException extends RuntimeException {

  private final List<String> campos;

  /** Creates the exception naming the invalid fields. */
  public ConfiguracaoInvalidaException(List<String> campos) {
    super("Invalid simulator configuration: " + String.join(", ", campos));
    this.campos = List.copyOf(campos);
  }

  /** Names of the invalid fields, as in the request. */
  public List<String> campos() {
    return campos;
  }
}
