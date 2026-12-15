package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** The fields of a lot are missing or inconsistent; carries every problem, in Portuguese. */
public class LoteInvalidoException extends RuntimeException {

  private final List<String> problemas;

  /** Creates the exception for the given problems. */
  public LoteInvalidoException(List<String> problemas) {
    super("Invalid lot: " + problemas.size() + " problem(s)");
    this.problemas = List.copyOf(problemas);
  }

  /** The problems found. */
  public List<String> problemas() {
    return problemas;
  }
}
