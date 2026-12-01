package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TipoImagemTest {

  static byte[] png() {
    return new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
  }

  static byte[] jpeg() {
    return new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
  }

  static byte[] webp() {
    return "RIFF....WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
  }

  @Test
  void detectsThreeFormatsByTheirLeadingBytes() {
    assertThat(TipoImagem.detectar(png())).contains(TipoImagem.PNG);
    assertThat(TipoImagem.detectar(jpeg())).contains(TipoImagem.JPEG);
    assertThat(TipoImagem.detectar(webp())).contains(TipoImagem.WEBP);
  }

  @Test
  void textAndEmptyContentAreNotImages() {
    assertThat(TipoImagem.detectar("just text".getBytes(StandardCharsets.UTF_8))).isEmpty();
    assertThat(TipoImagem.detectar(new byte[0])).isEmpty();
  }

  @Test
  void riffWithoutWebpMarkerAndTruncatedHeadersAreRejected() {
    assertThat(TipoImagem.detectar("RIFF....WAVEfmt ".getBytes(StandardCharsets.ISO_8859_1)))
        .isEmpty();
    assertThat(TipoImagem.detectar("RIFF".getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
    assertThat(TipoImagem.detectar(new byte[] {(byte) 0x89, 'P'})).isEmpty();
  }

  @Test
  void extensionsMapBackToTypes() {
    assertThat(TipoImagem.deExtensao("png")).contains(TipoImagem.PNG);
    assertThat(TipoImagem.deExtensao("jpg")).contains(TipoImagem.JPEG);
    assertThat(TipoImagem.deExtensao("webp")).contains(TipoImagem.WEBP);
    assertThat(TipoImagem.deExtensao("exe")).isEqualTo(Optional.empty());
    assertThat(TipoImagem.PNG.contentType()).isEqualTo("image/png");
  }

  @Test
  void pageMathRoundsUp() {
    assertThat(
            new br.pucrs.eventflow.inventario.application.Pagina<>(java.util.List.of(), 25, 0, 10)
                .totalPaginas())
        .isEqualTo(3);
  }
}
