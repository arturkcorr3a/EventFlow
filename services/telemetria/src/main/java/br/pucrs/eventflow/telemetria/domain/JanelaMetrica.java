package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** One-minute UTC tumbling window derived from event time (US-42.1). */
public record JanelaMetrica(Instant inicio) {

  /** Truncates any provided instant to the start of its UTC minute. */
  public JanelaMetrica {
    if (inicio == null) {
      throw new TelemetriaInvalidaException("janela inicio is required");
    }
    inicio = inicio.truncatedTo(ChronoUnit.MINUTES);
  }

  /** Returns the 1-minute window containing {@code instante}. */
  public static JanelaMetrica de(Instant instante) {
    return new JanelaMetrica(instante);
  }
}
