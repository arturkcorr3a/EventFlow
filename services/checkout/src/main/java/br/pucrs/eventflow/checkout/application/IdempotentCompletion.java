package br.pucrs.eventflow.checkout.application;

/**
 * Completes an idempotent request with the result of its use case (US-28, design D5). The use case
 * calls it inside the transaction that stores its effect, so that the key is completed if, and only
 * if, the effect is committed.
 *
 * @param <T> the result of the use case
 */
@FunctionalInterface
public interface IdempotentCompletion<T> {

  /**
   * Records the response for this result.
   *
   * @throws IllegalStateException when the key was taken over by another request; the caller's
   *     transaction must then roll back
   */
  void complete(T result);

  /** A completion that records nothing, for callers without an idempotency key. */
  static <T> IdempotentCompletion<T> none() {
    return result -> {};
  }
}
