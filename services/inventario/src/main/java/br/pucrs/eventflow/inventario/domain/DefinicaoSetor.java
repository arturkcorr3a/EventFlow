package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/**
 * A sector as the organizer describes it: a general admission area ({@code capacidade}) or a
 * numbered one, given either as a {@code grade} or as explicit {@code filas}. Unchecked: {@link
 * Mapa#de} validates.
 */
public record DefinicaoSetor(
    String nome, String tipo, Integer capacidade, Grade grade, List<DefinicaoFila> filas) {

  /** Rows by seats per row. */
  public record Grade(Integer filas, Integer assentosPorFila) {}

  /** One explicit row. */
  public record DefinicaoFila(String rotulo, Integer assentos) {}
}
