package br.pucrs.eventflow.checkout.application;

/**
 * Thrown when the {@code Idempotency-Key} of a request cannot be honored (US-28, design D10). The
 * reasons and their error codes are the same as in the payment simulator (US-29).
 */
public class IdempotencyKeyException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final Reason reason;

  /** Creates the exception for the given reason. */
  public IdempotencyKeyException(Reason reason) {
    super("Idempotency-Key rejected: " + reason);
    this.reason = reason;
  }

  /** Why the key was rejected. */
  public Reason reason() {
    return reason;
  }

  /** Why the key was rejected. */
  public enum Reason {
    /** Header absent or blank (400). */
    MISSING,
    /** Longer than {@link IdempotencyKey#MAX_LENGTH} characters (400). */
    INVALID,
    /** Used before with a different request (422). */
    REUSED,
    /** Still being processed by another request (409). */
    IN_PROGRESS
  }
}
