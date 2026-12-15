package br.pucrs.eventflow.checkout.application;

import java.util.UUID;

/**
 * An {@code Idempotency-Key} in its scope: the customer of the token and the operation of the route
 * (US-28, design D2).
 *
 * @param clienteId the {@code sub} of the access token
 * @param operacao the purchase operation of the route
 * @param chave the value of the header, 1 to {@value #MAX_LENGTH} characters
 */
public record IdempotencyKey(UUID clienteId, IdempotencyOperation operacao, String chave) {

  /** Longest accepted key, as in the payment simulator (US-29). */
  public static final int MAX_LENGTH = 255;

  /**
   * Validates the header of a request.
   *
   * @throws IdempotencyKeyException {@code MISSING} when the header is absent or blank, {@code
   *     INVALID} when it is longer than {@value #MAX_LENGTH} characters
   */
  public static IdempotencyKey of(UUID clienteId, IdempotencyOperation operacao, String header) {
    if (header == null || header.isBlank()) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.MISSING);
    }
    if (header.length() > MAX_LENGTH) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.INVALID);
    }
    return new IdempotencyKey(clienteId, operacao, header);
  }
}
