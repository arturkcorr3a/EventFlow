package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** What an event is made of at publication time: its sectors (the map) and whether it has lots. */
public record Composicao(List<SetorResumo> setores, boolean possuiLote) {

  /** Whether at least one sector (numbered or general admission) is defined. */
  public boolean possuiMapa() {
    return !setores.isEmpty();
  }
}
