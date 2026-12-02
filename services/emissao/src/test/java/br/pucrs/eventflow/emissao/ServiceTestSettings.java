package br.pucrs.eventflow.emissao;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings every start of the service needs besides the database and Keycloak, with test values:
 * the ticket key and PDF directory (US-35) and Kafka (US-34).
 */
final class ServiceTestSettings {

  /** A fictitious key of 32 bytes, for tests only. */
  static final String TOKEN_SECRET = "test-only-ticket-key-32-bytes-ok";

  private ServiceTestSettings() {}

  /**
   * The arguments of a test that does not use Kafka: a new PDF directory, an unreachable broker and
   * the order.paid consumer and the outbox relay switched off.
   */
  static List<String> args() {
    List<String> args = new ArrayList<>(ticketArgs(TOKEN_SECRET, newPdfDirectory()));
    args.addAll(withoutKafka());
    return args;
  }

  /** The command-line arguments with the given key and PDF directory. */
  static List<String> ticketArgs(String tokenSecret, Path pdfDirectory) {
    return List.of("--INGRESSO_TOKEN_SECRET=" + tokenSecret, "--PDF_STORAGE_DIR=" + pdfDirectory);
  }

  /** Kafka and e-mail arguments of a test that uses neither. */
  static List<String> withoutKafka() {
    return List.of(
        "--KAFKA_BOOTSTRAP_SERVERS=localhost:1",
        "--spring.kafka.listener.auto-startup=false",
        "--outbox.relay.enabled=false",
        "--SMTP_HOST=localhost",
        "--SMTP_PORT=1",
        "--emissao.notificacao.envio.enabled=false");
  }

  /** A new empty directory for the PDFs of one test. */
  static Path newPdfDirectory() {
    try {
      return Files.createTempDirectory("ingressos-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
