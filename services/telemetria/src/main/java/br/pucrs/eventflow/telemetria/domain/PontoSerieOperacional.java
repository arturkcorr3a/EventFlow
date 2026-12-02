package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.Objects;

/** Single timestamped sample in an operational time series (US-44). */
public record PontoSerieOperacional(Instant instante, double valor) {

  /** Validates timestamp and normalizes non-finite or negative values to zero. */
  public PontoSerieOperacional {
    Objects.requireNonNull(instante, "instante");
    if (!Double.isFinite(valor) || valor < 0.0) {
      valor = 0.0;
    }
  }
}
