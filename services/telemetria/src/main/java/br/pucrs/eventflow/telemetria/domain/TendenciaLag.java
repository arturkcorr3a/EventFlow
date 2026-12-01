package br.pucrs.eventflow.telemetria.domain;

/** Trend of a Kafka consumer group's lag compared to the recent baseline (US-44). */
public enum TendenciaLag {
  SUBINDO,
  ESTAVEL,
  CAINDO;

  private static final long TOLERANCIA_ESTAVEL = 5L;

  /**
   * Determines whether the lag is rising, falling or stable relative to a previous sample.
   *
   * @param lagAtual current lag in messages
   * @param lagAnterior previous lag in messages
   * @return the classified trend
   */
  public static TendenciaLag classificar(long lagAtual, long lagAnterior) {
    if (lagAtual - lagAnterior > TOLERANCIA_ESTAVEL) {
      return SUBINDO;
    }
    if (lagAnterior - lagAtual > TOLERANCIA_ESTAVEL) {
      return CAINDO;
    }
    return ESTAVEL;
  }
}
