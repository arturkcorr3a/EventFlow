package br.pucrs.eventflow.emissao.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Requirement "PDF armazenado e não regerado" of the ingresso-pdf spec (US-35). */
class LocalPdfStorageTest {

  static final String REF = "3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b.pdf";
  static final byte[] PDF = "%PDF-1.7 first".getBytes(StandardCharsets.US_ASCII);

  @TempDir Path directory;

  @Test
  void pdfIsStoredUnderItsReference() throws IOException {
    LocalPdfStorage storage = new LocalPdfStorage(directory);

    assertThat(storage.storeIfAbsent(REF, PDF)).isTrue();

    assertThat(storage.exists(REF)).isTrue();
    assertThat(Files.readAllBytes(directory.resolve(REF))).startsWith("%PDF-".getBytes());
    assertThat(files()).containsExactly(REF);
  }

  @Test
  void storedPdfIsNotWrittenAgain() throws IOException {
    LocalPdfStorage storage = new LocalPdfStorage(directory);
    storage.storeIfAbsent(REF, PDF);
    Path file = directory.resolve(REF);
    FileTime modified = FileTime.fromMillis(1_000_000_000_000L);
    Files.setLastModifiedTime(file, modified);

    boolean stored = storage.storeIfAbsent(REF, "%PDF-1.7 second".getBytes());

    assertThat(stored).isFalse();
    assertThat(Files.readAllBytes(file)).isEqualTo(PDF);
    assertThat(Files.getLastModifiedTime(file)).isEqualTo(modified);
    assertThat(files()).containsExactly(REF);
  }

  @Test
  void readGivesBackTheStoredBytes() {
    LocalPdfStorage storage = new LocalPdfStorage(directory);
    storage.storeIfAbsent(REF, PDF);

    assertThat(storage.read(REF)).isEqualTo(PDF);
  }

  @Test
  void referenceOutOfTheDirectoryIsRefused() {
    LocalPdfStorage storage = new LocalPdfStorage(directory);

    for (String ref :
        new String[] {"../segredo.pdf", "sub/x.pdf", "..\\x.pdf", "x.txt", ".x.pdf", "", null}) {
      assertThatThrownBy(() -> storage.read(ref))
          .as(String.valueOf(ref))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> storage.storeIfAbsent(ref, PDF))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void failedWriteLeavesNothingAndTheNextCallStores() throws IOException {
    LocalPdfStorage failing =
        new LocalPdfStorage(
            directory,
            (file, bytes) -> {
              Files.write(file, Arrays.copyOf(bytes, bytes.length / 2));
              throw new IOException("disk full");
            });

    assertThatThrownBy(() -> failing.storeIfAbsent(REF, PDF))
        .isInstanceOf(UncheckedIOException.class);

    assertThat(files()).isEmpty();
    LocalPdfStorage storage = new LocalPdfStorage(directory);
    assertThat(storage.storeIfAbsent(REF, PDF)).isTrue();
    assertThat(storage.read(REF)).isEqualTo(PDF);
  }

  @Test
  void missingDirectoryIsCreated() {
    Path nested = directory.resolve("a").resolve("b");

    new LocalPdfStorage(nested).storeIfAbsent(REF, PDF);

    assertThat(nested.resolve(REF)).exists();
  }

  private String[] files() throws IOException {
    try (Stream<Path> files = Files.list(directory)) {
      return files.map(file -> file.getFileName().toString()).toArray(String[]::new);
    }
  }
}
