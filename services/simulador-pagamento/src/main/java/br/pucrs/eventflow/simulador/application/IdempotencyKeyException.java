package br.pucrs.eventflow.simulador.application;

/** Thrown when the {@code Idempotency-Key} of a charge cannot be honored (design D6). */
public class IdempotencyKeyException extends RuntimeException {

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
    /** Header absent or blank. */
    MISSING,
    /** Longer than {@link CobrancaService#MAX_KEY_LENGTH} characters. */
    INVALID,
    /** Used before with a different body. */
    REUSED,
    /** Still being processed by another request. */
    IN_PROGRESS
  }
}
