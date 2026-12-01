package br.pucrs.eventflow.emissao.document;

import br.pucrs.eventflow.emissao.application.PdfStorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The PDFs of the tickets in a local directory, {@code PDF_STORAGE_DIR}, the {@code ingressos-pdf}
 * volume in Docker Compose (US-35, design D5).
 *
 * <p>A PDF is written to a hidden temporary file in the same directory and then linked to its final
 * name, an atomic step that fails when the name already exists. So no reader ever sees half a file,
 * a stored PDF is never overwritten, and a failed write leaves nothing behind.
 */
@Component
class LocalPdfStorage implements PdfStorage {

  /** A plain file name ending in {@code .pdf}: no directory, no {@code ..}. */
  private static final Pattern PDF_REF = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]*\\.pdf$");

  /** Writes the bytes of a file; replaced in tests to simulate a failure. */
  @FunctionalInterface
  interface FileWriter {
    void write(Path file, byte[] bytes) throws IOException;
  }

  private final Path directory;
  private final FileWriter writer;

  @Autowired
  LocalPdfStorage(@Value("${emissao.ingresso.pdf-dir}") Path directory) {
    this(directory, Files::write);
  }

  LocalPdfStorage(Path directory, FileWriter writer) {
    try {
      this.directory = Files.createDirectories(directory).toRealPath();
    } catch (IOException e) {
      throw new UncheckedIOException("Could not create PDF_STORAGE_DIR " + directory, e);
    }
    this.writer = writer;
  }

  @Override
  public boolean exists(String pdfRef) {
    return Files.exists(resolve(pdfRef));
  }

  @Override
  public boolean storeIfAbsent(String pdfRef, byte[] pdf) {
    Path target = resolve(pdfRef);
    if (Files.exists(target)) {
      return false;
    }
    Path temporary = null;
    try {
      temporary = Files.createTempFile(directory, "." + pdfRef + "-", ".part");
      writer.write(temporary, pdf);
      Files.createLink(target, temporary);
      return true;
    } catch (FileAlreadyExistsException e) {
      // A concurrent call stored it first: the stored PDF stays as it is.
      return false;
    } catch (IOException e) {
      throw new UncheckedIOException("Could not store " + pdfRef, e);
    } finally {
      deleteQuietly(temporary);
    }
  }

  @Override
  public byte[] read(String pdfRef) {
    try {
      return Files.readAllBytes(resolve(pdfRef));
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read " + pdfRef, e);
    }
  }

  /**
   * The file of {@code pdfRef} inside the directory.
   *
   * @throws IllegalArgumentException when it is not a plain PDF file name of the directory
   */
  private Path resolve(String pdfRef) {
    if (pdfRef == null || !PDF_REF.matcher(pdfRef).matches()) {
      throw new IllegalArgumentException("Not a PDF reference: " + pdfRef);
    }
    Path file = directory.resolve(pdfRef).normalize();
    if (!directory.equals(file.getParent())) {
      throw new IllegalArgumentException("Not a PDF reference: " + pdfRef);
    }
    return file;
  }

  private static void deleteQuietly(Path file) {
    if (file == null) {
      return;
    }
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      // A leftover hidden .part file does not affect the stored PDFs.
    }
  }
}
