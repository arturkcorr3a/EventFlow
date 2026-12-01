package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.ArmazenamentoImagem;
import br.pucrs.eventflow.inventario.domain.TipoImagem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Event images as files in a local directory (a Docker volume in the Compose environment). */
@Component
class ArmazenamentoImagemLocal implements ArmazenamentoImagem {

  /** Only names this class generates are ever read: no separators, so no path traversal. */
  private static final Pattern NOME =
      Pattern.compile(
          "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(png|jpg|webp)$");

  private final Path diretorio;

  ArmazenamentoImagemLocal(@Value("${IMAGENS_DIR}") String diretorio) {
    this.diretorio = Path.of(diretorio).toAbsolutePath().normalize();
    try {
      Files.createDirectories(this.diretorio);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot create the images directory " + diretorio, e);
    }
  }

  @Override
  public String salvar(byte[] conteudo, TipoImagem tipo) {
    String nome = UUID.randomUUID() + "." + tipo.extensao();
    try {
      Path temporario = Files.createTempFile(diretorio, "upload-", ".tmp");
      try {
        Files.write(temporario, conteudo);
        Files.move(temporario, diretorio.resolve(nome), StandardCopyOption.ATOMIC_MOVE);
      } finally {
        Files.deleteIfExists(temporario);
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot store the image", e);
    }
    return nome;
  }

  @Override
  public void remover(String nome) {
    if (!NOME.matcher(nome).matches()) {
      return;
    }
    try {
      Files.deleteIfExists(diretorio.resolve(nome));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot delete the image", e);
    }
  }

  @Override
  public Optional<byte[]> ler(String nome) {
    if (!NOME.matcher(nome).matches()) {
      return Optional.empty();
    }
    Path arquivo = diretorio.resolve(nome);
    try {
      return Files.isRegularFile(arquivo)
          ? Optional.of(Files.readAllBytes(arquivo))
          : Optional.empty();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read the image", e);
    }
  }
}
