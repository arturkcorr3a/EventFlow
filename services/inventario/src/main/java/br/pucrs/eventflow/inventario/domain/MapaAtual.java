package br.pucrs.eventflow.inventario.domain;

import java.util.List;
import java.util.UUID;

/** The map as stored, with the id and state of every seat. */
public record MapaAtual(List<Setor> setores) {

  /** A stored sector. */
  public record Setor(UUID id, String nome, TipoSetor tipo, int capacidade, List<Fila> filas) {}

  /** A stored row. */
  public record Fila(UUID id, String rotulo, List<Assento> assentos) {}

  /** A stored seat. */
  public record Assento(UUID id, String numero, EstadoAssento estado) {}
}
