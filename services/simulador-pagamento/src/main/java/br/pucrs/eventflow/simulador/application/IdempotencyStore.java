package br.pucrs.eventflow.simulador.application;

/**
 * Idempotency keys of the charge creation and of the refund (design D6 of US-29, D3 of US-30). A
 * key is claimed before any effect and either completed with the answer or released when the
 * request fails.
 *
 * @param <R> the answer kept under a completed key
 */
public interface IdempotencyStore<R> {

  /**
   * Claims a key for a request whose normalized body has the given hash.
   *
   * @return {@link Started} when the key is new and now belongs to the caller; otherwise what the
   *     key already holds
   */
  Claim<R> claim(String key, String requestHash);

  /** Stores the answer of a claimed key. */
  void complete(String key, R response);

  /** Forgets a claimed key, so a repetition is processed as a new request. */
  void release(String key);

  /** Outcome of {@link #claim}. */
  sealed interface Claim<R> permits Started, Replay, InProgress, Mismatch {}

  /** The key was free; the caller processes the request. */
  record Started<R>() implements Claim<R> {}

  /** The key was completed with the same body; the stored answer is returned again. */
  record Replay<R>(R response) implements Claim<R> {}

  /** The key is still being processed by another request with the same body. */
  record InProgress<R>() implements Claim<R> {}

  /** The key was used with a different body. */
  record Mismatch<R>() implements Claim<R> {}
}
