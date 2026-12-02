package br.pucrs.eventflow.emissao.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * How many times a receipt is tried and how long to wait between tries (US-36, design D7): the wait
 * starts at {@code esperaInicial} and doubles after each failure.
 */
public record PoliticaRetentativa(int maxTentativas, Duration esperaInicial) {

  /** 5 attempts, waiting 1, 2, 4 and 8 minutes between them. */
  public static final PoliticaRetentativa PADRAO =
      new PoliticaRetentativa(5, Duration.ofMinutes(1));

  /** Requires at least one attempt and a positive wait. */
  public PoliticaRetentativa {
    if (maxTentativas < 1) {
      throw new IllegalArgumentException("maxTentativas must be at least 1");
    }
    Objects.requireNonNull(esperaInicial, "esperaInicial");
    if (esperaInicial.isNegative() || esperaInicial.isZero()) {
      throw new IllegalArgumentException("esperaInicial must be positive");
    }
  }

  /** Whether no attempt is left after {@code tentativas} failed ones. */
  public boolean esgotada(int tentativas) {
    return tentativas >= maxTentativas;
  }

  /** The wait after the {@code tentativas}-th failure: the initial wait, doubled each time. */
  public Duration esperaApos(int tentativas) {
    if (tentativas < 1) {
      throw new IllegalArgumentException("tentativas must be at least 1");
    }
    return esperaInicial.multipliedBy(1L << Math.min(tentativas - 1, 30));
  }
}
