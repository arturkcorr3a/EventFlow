package br.pucrs.eventflow.telemetria.domain;

import java.util.UUID;

/** Sector reference carried inside {@code event.published}. */
public record SetorPublicado(UUID setorId, String nome, TipoSetor tipo, int capacidade) {

  /** Validates sector identity and capacity. */
  public SetorPublicado {
    if (setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required");
    }
    if (nome == null || nome.isBlank()) {
      throw new TelemetriaInvalidaException("setor nome is required");
    }
    nome = nome.trim();
    if (tipo == null) {
      throw new TelemetriaInvalidaException("setor tipo is required");
    }
    if (capacidade <= 0) {
      throw new TelemetriaInvalidaException("setor capacidade must be positive");
    }
  }
}
