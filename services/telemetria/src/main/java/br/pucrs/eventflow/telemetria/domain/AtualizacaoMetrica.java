package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.UUID;

/** Real-time metric update pushed over WebSocket after a window increment commits. */
public record AtualizacaoMetrica(
    UUID eventoId, Instant janelaInicio, MetricaJanela janela, MetricasAcumuladas acumulado) {

  /** Validates required snapshot fields. */
  public AtualizacaoMetrica {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (janelaInicio == null) {
      throw new TelemetriaInvalidaException("janelaInicio is required");
    }
    if (janela == null) {
      throw new TelemetriaInvalidaException("janela is required");
    }
    if (acumulado == null) {
      throw new TelemetriaInvalidaException("acumulado is required");
    }
  }
}
