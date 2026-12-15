package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** The map description is invalid; carries every problem found, in Portuguese, for the user. */
public class MapaInvalidoException extends RuntimeException {

  private final List<String> problemas;

  /** Creates the exception for the given problems. */
  public MapaInvalidoException(List<String> problemas) {
    super("Invalid seat map: " + problemas.size() + " problem(s)");
    this.problemas = List.copyOf(problemas);
  }

  /** The problems found. */
  public List<String> problemas() {
    return problemas;
  }
}
