package br.pucrs.eventflow.checkout.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code eventflow.idempotencia} block of {@code application.yaml} (US-28, design D12).
 *
 * @param ttl how long a key lives after it is claimed
 * @param processingTimeout how long a key may stay in processing before it can be taken over
 * @param cleanupIntervalMs interval between two runs of the cleanup of expired keys
 */
@ConfigurationProperties("eventflow.idempotencia")
record IdempotencyProperties(Duration ttl, Duration processingTimeout, long cleanupIntervalMs) {}
