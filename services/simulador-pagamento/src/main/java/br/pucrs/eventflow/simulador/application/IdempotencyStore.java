package br.pucrs.eventflow.simulador.application;

/**
 * Idempotency keys of the charge creation (design D6). A key is claimed before any effect and
 * either completed with the answer or released when the request fails.
 */
public interface IdempotencyStore {

  /**
   * Claims a key for a request whose normalized body has the given hash.
   *
   * @return {@link Started} when the key is new and now belongs to the caller; otherwise what the
   *     key already holds
   */
  Claim claim(String key, String requestHash);

  /** Stores the answer of a claimed key. */
  void complete(String key, CobrancaAceita response);

  /** Forgets a claimed key, so a repetition is processed as a new request. */
  void release(String key);

  /** Outcome of {@link #claim}. */
  sealed interface Claim permits Started, Replay, InProgress, Mismatch {}

  /** The key was free; the caller processes the request. */
  record Started() implements Claim {}

  /** The key was completed with the same body; the stored answer is returned again. */
  record Replay(CobrancaAceita response) implements Claim {}

  /** The key is still being processed by another request with the same body. */
  record InProgress() implements Claim {}

  /** The key was used with a different body. */
  record Mismatch() implements Claim {}
}
