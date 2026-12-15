package br.pucrs.eventflow.checkout.application;

import java.time.Instant;
import java.util.Optional;

/** Storage of the idempotency keys, the {@code chave_idempotencia} table (outbound port). */
public interface IdempotencyKeyRepository {

  /**
   * Stores a new key in processing, unless the key already exists.
   *
   * @return whether the key was inserted
   */
  boolean insertIfAbsent(
      IdempotencyKey key, String requestHash, Instant criadaEm, Instant expiraEm);

  /** The stored key, if any. */
  Optional<StoredKey> find(IdempotencyKey key);

  /**
   * Starts an expired or stuck key over, in processing, provided it still holds the {@code
   * criada_em} that was read.
   *
   * @return whether the key was taken over
   */
  boolean restart(
      IdempotencyKey key,
      Instant previousCriadaEm,
      String requestHash,
      Instant criadaEm,
      Instant expiraEm);

  /**
   * Completes a key in processing with its response, provided it still holds the claim mark.
   *
   * @return whether the key was completed
   */
  boolean complete(IdempotencyKey key, Instant claimedAt, StoredResponse response);

  /**
   * Deletes a key in processing, provided it still holds the claim mark.
   *
   * @return whether the key was deleted
   */
  boolean release(IdempotencyKey key, Instant claimedAt);

  /**
   * Deletes the keys whose expiration is not after {@code now}.
   *
   * @return how many keys were deleted
   */
  int deleteExpired(Instant now);

  /**
   * A stored key.
   *
   * @param requestHash the hash of the request that claimed it
   * @param response the original response; {@code null} while the key is in processing
   * @param criadaEm when it was claimed
   * @param expiraEm when it expires
   */
  record StoredKey(
      String requestHash, StoredResponse response, Instant criadaEm, Instant expiraEm) {

    /** Whether the key holds its response ({@code CONCLUIDA}). */
    public boolean completed() {
      return response != null;
    }
  }
}
