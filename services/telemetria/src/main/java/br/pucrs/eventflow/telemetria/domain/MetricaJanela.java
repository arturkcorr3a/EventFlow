package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** Aggregated metrics for one event inside a single 1-minute UTC window. */
public record MetricaJanela(
    UUID eventoId,
    Instant janelaInicio,
    int visitas,
    int ingressosVendidos,
    BigDecimal receita,
    int reservasCriadas,
    int reservasExpiradas,
    int reservasCanceladas,
    int pedidosPagos) {

  /** Validates identifiers and normalizes null revenue to zero. */
  public MetricaJanela {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (janelaInicio == null) {
      throw new TelemetriaInvalidaException("janelaInicio is required");
    }
    if (receita == null) {
      receita = BigDecimal.ZERO;
    }
  }

  /** Visit-to-purchase conversion ratio ({@code pedidosPagos / visitas}), or zero if no visits. */
  public BigDecimal taxaConversao() {
    if (visitas <= 0) {
      return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    }
    return BigDecimal.valueOf(pedidosPagos)
        .divide(BigDecimal.valueOf(visitas), 4, RoundingMode.HALF_UP);
  }
}
