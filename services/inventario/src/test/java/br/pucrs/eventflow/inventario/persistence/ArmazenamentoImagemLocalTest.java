package br.pucrs.eventflow.inventario.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.domain.TipoImagem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArmazenamentoImagemLocalTest {

  @TempDir Path dir;

  ArmazenamentoImagemLocal storage;

  @BeforeEach
  void setUp() {
    storage = new ArmazenamentoImagemLocal(dir.resolve("imagens").toString());
  }

  private long filesIn(Path path) throws IOException {
    try (Stream<Path> files = Files.list(path)) {
      return files.count();
    }
  }

  @Test
  void storesUnderGeneratedNameWithExtensionOfTheType() throws IOException {
    String name = storage.salvar(new byte[] {1, 2, 3}, TipoImagem.JPEG);

    assertThat(name).matches("[0-9a-f-]{36}\\.jpg");
    assertThat(storage.ler(name)).hasValueSatisfying(c -> assertThat(c).containsExactly(1, 2, 3));
    assertThat(filesIn(dir.resolve("imagens"))).isEqualTo(1); // no temporary file left behind
  }

  @Test
  void removeDeletesTheFileAndToleratesMissingOnes() {
    String name = storage.salvar(new byte[] {1}, TipoImagem.PNG);

    storage.remover(name);
    storage.remover(name);

    assertThat(storage.ler(name)).isEmpty();
  }

  @Test
  void namesOutsideTheGeneratedPatternAreNeverReadOrDeleted() throws IOException {
    Path outside = Files.writeString(dir.resolve("segredo.png"), "x");
    assertThat(outside).exists();
    assertThat(storage.ler("../segredo.png")).isEmpty();
    assertThat(storage.ler("..%2Fsegredo.png")).isEmpty();
    assertThat(storage.ler("segredo.png")).isEmpty();
    storage.remover("../segredo.png");

    assertThat(outside).exists();
  }

  @Test
  void unknownButWellFormedNameIsEmpty() {
    assertThat(storage.ler("00000000-0000-0000-0000-000000000000.png")).isEmpty();
  }
}
