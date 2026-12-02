package br.pucrs.eventflow.checkout.application;

import java.time.Instant;

/**
 * A key claimed by the current request (US-28, design D5).
 *
 * @param key the claimed key
 * @param claimedAt the {@code criada_em} written by the claim; completion and release only touch
 *     the row while it still holds this mark
 */
public record IdempotencyClaim(IdempotencyKey key, Instant claimedAt) {}
