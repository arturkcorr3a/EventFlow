package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.UUID;

/** Single navigation interaction inside a collection batch. */
public record ItemNavegacao(UUID eventoId, TipoNavegacao tipo, UUID setorId, Instant ocorridoEm) {

  /** Validates the navigation item fields. */
  public ItemNavegacao {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (tipo == null) {
      throw new TelemetriaInvalidaException("tipo is required");
    }
    if (tipo == TipoNavegacao.SELECAO_ASSENTO && setorId == null) {
      throw new TelemetriaInvalidaException("setorId is required for SELECAO_ASSENTO");
    }
    if (ocorridoEm == null) {
      throw new TelemetriaInvalidaException("ocorridoEm is required");
    }
  }
}
