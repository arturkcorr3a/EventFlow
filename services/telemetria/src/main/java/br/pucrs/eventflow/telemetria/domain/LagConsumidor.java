package br.pucrs.eventflow.telemetria.domain;

import java.util.Objects;

/** Kafka consumer group lag on a topic, together with its recent trend (US-44). */
public record LagConsumidor(
    String topico, String grupoConsumidor, long lag, TendenciaLag tendencia) {

  /** Validates mandatory fields and clamps negative lag values to zero. */
  public LagConsumidor {
    Objects.requireNonNull(topico, "topico");
    Objects.requireNonNull(grupoConsumidor, "grupoConsumidor");
    Objects.requireNonNull(tendencia, "tendencia");
    if (lag < 0) {
      lag = 0;
    }
  }
}
