package br.pucrs.eventflow.inventario.domain;

import java.util.Optional;

/** Image formats accepted for events, recognised by their first bytes and never by file name. */
public enum TipoImagem {
  PNG("png", "image/png"),
  JPEG("jpg", "image/jpeg"),
  WEBP("webp", "image/webp");

  private final String extensao;
  private final String contentType;

  TipoImagem(String extensao, String contentType) {
    this.extensao = extensao;
    this.contentType = contentType;
  }

  /** File extension used to store images of this type. */
  public String extensao() {
    return extensao;
  }

  /** Media type served for images of this type. */
  public String contentType() {
    return contentType;
  }

  /** Detects the type from the leading bytes of the content, or empty when it is not accepted. */
  public static Optional<TipoImagem> detectar(byte[] c) {
    if (startsWith(c, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
      return Optional.of(PNG);
    }
    if (startsWith(c, 0xFF, 0xD8, 0xFF)) {
      return Optional.of(JPEG);
    }
    if (startsWith(c, 'R', 'I', 'F', 'F') && c.length >= 12 && startsAt(c, 8, 'W', 'E', 'B', 'P')) {
      return Optional.of(WEBP);
    }
    return Optional.empty();
  }

  /** The type whose stored files use this extension. */
  public static Optional<TipoImagem> deExtensao(String extensao) {
    for (TipoImagem tipo : values()) {
      if (tipo.extensao.equals(extensao)) {
        return Optional.of(tipo);
      }
    }
    return Optional.empty();
  }

  private static boolean startsWith(byte[] c, int... prefix) {
    return startsAt(c, 0, prefix);
  }

  private static boolean startsAt(byte[] c, int offset, int... expected) {
    if (c.length < offset + expected.length) {
      return false;
    }
    for (int i = 0; i < expected.length; i++) {
      if ((c[offset + i] & 0xFF) != expected[i]) {
        return false;
      }
    }
    return true;
  }
}
