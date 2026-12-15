package br.pucrs.eventflow.checkout.application;

/**
 * Lets a single service instance run the outbox relay at a time, so that a later row of an
 * aggregate is never published by one instance while an earlier row waits in another (US-31, design
 * D3).
 */
public interface OutboxRelayLock {

  /**
   * Tries to take the relay lock for the current transaction, without waiting. The lock is released
   * when the transaction ends, also when the instance dies.
   *
   * @return whether this transaction holds the lock
   */
  boolean tryAcquire();
}
