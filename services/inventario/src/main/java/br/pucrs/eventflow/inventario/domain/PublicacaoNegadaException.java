package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** The event does not meet every publication condition; carries all the unmet ones. */
public class PublicacaoNegadaException extends RuntimeException {

  /**
   * Unmet conditions: {@code SEM_IMAGEM}, {@code DATA_PASSADA}, {@code SEM_MAPA}, {@code SEM_LOTE}.
   */
  private final List<String> pendencias;

  /** Creates the exception for the given unmet conditions. */
  public PublicacaoNegadaException(List<String> pendencias) {
    super("Event cannot be published: " + String.join(", ", pendencias));
    this.pendencias = List.copyOf(pendencias);
  }

  /** The unmet conditions. */
  public List<String> pendencias() {
    return pendencias;
  }
}
