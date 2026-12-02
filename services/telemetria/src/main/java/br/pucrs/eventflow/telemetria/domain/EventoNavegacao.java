package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.UUID;

/** Persisted raw navigation event consumed from {@code telemetria.navegacao}. */
public record EventoNavegacao(
    UUID id,
    UUID eventoId,
    String sessaoId,
    UUID clienteId,
    TipoNavegacao tipo,
    UUID setorId,
    Instant ocorridoEm) {

  /** Validates the persisted navigation event fields. */
  public EventoNavegacao {
    if (id == null) {
      throw new TelemetriaInvalidaException("id is required");
    }
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (sessaoId == null || sessaoId.isBlank()) {
      throw new TelemetriaInvalidaException("sessaoId is required");
    }
    sessaoId = sessaoId.trim();
    if (sessaoId.length() > LoteNavegacao.MAX_SESSAO_ID_LENGTH) {
      throw new TelemetriaInvalidaException("sessaoId exceeds maximum length");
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
