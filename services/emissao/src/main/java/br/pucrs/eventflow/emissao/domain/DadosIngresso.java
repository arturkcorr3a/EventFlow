package br.pucrs.eventflow.emissao.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * What is printed on a ticket (US-35): copies of the event, the place and the holder taken from
 * {@code order.paid}, the code and the instant of issue, the time stamp of the document.
 *
 * <p>{@code assentoRotulo} is null in a standing sector. {@code emitidoEm} keeps whole seconds, the
 * precision of the time stamp and of the {@code iat} of the token.
 */
public record DadosIngresso(
    UUID ingressoId,
    String codigo,
    UUID eventoId,
    String eventoNome,
    Instant eventoDataHora,
    String eventoLocal,
    String setorNome,
    String assentoRotulo,
    String titularNome,
    Instant emitidoEm) {

  /**
   * Requires every field but the seat, rejects blank text and a code out of format.
   *
   * @throws IllegalArgumentException when a field is missing or invalid
   */
  public DadosIngresso {
    require(ingressoId, "ingressoId");
    require(eventoId, "eventoId");
    require(eventoDataHora, "eventoDataHora");
    require(emitidoEm, "emitidoEm");
    eventoNome = text(eventoNome, "eventoNome");
    eventoLocal = text(eventoLocal, "eventoLocal");
    setorNome = text(setorNome, "setorNome");
    titularNome = text(titularNome, "titularNome");
    if (!CodigoIngresso.isValido(codigo)) {
      throw new IllegalArgumentException("codigo is not a ticket code");
    }
    assentoRotulo = assentoRotulo == null || assentoRotulo.isBlank() ? null : assentoRotulo.strip();
    emitidoEm = emitidoEm.truncatedTo(ChronoUnit.SECONDS);
  }

  /** Whether the ticket is for a standing sector, without a seat. */
  public boolean isPista() {
    return assentoRotulo == null;
  }

  /** What the signed token of the QR Code carries. */
  public ClaimsIngresso claims() {
    return new ClaimsIngresso(ingressoId, codigo, eventoId, emitidoEm);
  }

  private static void require(Object value, String name) {
    if (value == null) {
      throw new IllegalArgumentException(name + " is required");
    }
  }

  private static String text(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value.strip();
  }
}
