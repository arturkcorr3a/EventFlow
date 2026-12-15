package br.pucrs.eventflow.checkout.application;

import java.time.Duration;

/**
 * Durations of the idempotency keys (US-28, design D8 and D9).
 *
 * @param ttl how long a key lives after it is claimed (24 hours by default)
 * @param processingTimeout how long a key may stay in processing before another request with the
 *     same body may take it over (60 seconds by default)
 */
public record IdempotencySettings(Duration ttl, Duration processingTimeout) {

  /** Rejects durations that are not positive. */
  public IdempotencySettings {
    if (ttl == null || ttl.isNegative() || ttl.isZero()) {
      throw new IllegalArgumentException("ttl must be positive");
    }
    if (processingTimeout == null || processingTimeout.isNegative() || processingTimeout.isZero()) {
      throw new IllegalArgumentException("processingTimeout must be positive");
    }
  }
}
