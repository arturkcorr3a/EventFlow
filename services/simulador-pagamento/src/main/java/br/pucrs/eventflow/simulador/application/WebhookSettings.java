package br.pucrs.eventflow.simulador.application;

import java.time.Duration;

/**
 * Fixed settings of the webhook delivery.
 *
 * @param timeout time limit of one delivery, connection included
 * @param retryInterval interval between automatic attempts
 * @param maxAttempts maximum number of automatic attempts, the first one included
 */
public record WebhookSettings(Duration timeout, Duration retryInterval, int maxAttempts) {

  /** Validates the settings. */
  public WebhookSettings {
    if (timeout.isNegative() || timeout.isZero() || retryInterval.isNegative() || maxAttempts < 1) {
      throw new IllegalArgumentException(
          "Invalid webhook settings: timeout must be positive, retry interval not negative and"
              + " max attempts at least 1");
    }
  }
}
