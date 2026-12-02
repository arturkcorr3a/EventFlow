package br.pucrs.eventflow.emissao;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The ticket settings every start of the service needs since US-35, with test values. */
final class TicketTestSettings {

  /** A fictitious key of 32 bytes, for tests only. */
  static final String TOKEN_SECRET = "test-only-ticket-key-32-bytes-ok";

  private TicketTestSettings() {}

  /** The command-line arguments with the key and a new temporary PDF directory. */
  static List<String> args() {
    return args(TOKEN_SECRET, newPdfDirectory());
  }

  /** The command-line arguments with the given key and PDF directory. */
  static List<String> args(String tokenSecret, Path pdfDirectory) {
    return List.of("--INGRESSO_TOKEN_SECRET=" + tokenSecret, "--PDF_STORAGE_DIR=" + pdfDirectory);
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
