package br.pucrs.eventflow.inventario.messaging;

/**
 * A message that retrying cannot fix: malformed JSON, unsupported {@code schemaVersion} or a
 * missing field. It goes straight to the dead letter topic (docs/estrutura-mensageria-kafka.md
 * §6.2).
 */
class MensagemInvalidaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  MensagemInvalidaException(String message) {
    super(message);
  }

  MensagemInvalidaException(String message, Throwable cause) {
    super(message, cause);
  }
}
