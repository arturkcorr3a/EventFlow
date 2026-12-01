package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.util.List;
import java.util.UUID;

/** A sector with its rows, as the organizer reads the map. */
public record SetorDoMapa(
    UUID id, String nome, TipoSetor tipo, int capacidade, List<FilaDoMapa> filas) {

  /** A row and how many seats it has. */
  public record FilaDoMapa(String rotulo, int assentos) {}
}
