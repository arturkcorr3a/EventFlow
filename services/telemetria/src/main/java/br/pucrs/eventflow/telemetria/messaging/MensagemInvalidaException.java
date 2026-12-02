package br.pucrs.eventflow.telemetria.messaging;

/** Non-retryable error for malformed JSON, unsupported schemaVersion or invalid domain payloads. */
class MensagemInvalidaException extends RuntimeException {

  MensagemInvalidaException(String message) {
    super(message);
  }

  MensagemInvalidaException(String message, Throwable cause) {
    super(message, cause);
  }
}
