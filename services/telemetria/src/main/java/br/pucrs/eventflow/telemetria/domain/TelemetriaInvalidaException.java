package br.pucrs.eventflow.telemetria.domain;

/** Raised when a navigation batch or consumed domain event violates a domain rule. */
public class TelemetriaInvalidaException extends RuntimeException {

  /** Creates an exception explaining the violated telemetry domain rule. */
  public TelemetriaInvalidaException(String message) {
    super(message);
  }
}
