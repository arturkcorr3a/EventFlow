package br.pucrs.eventflow.emissao.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * The document of an issued ticket (US-35): the signed token of its QR Code and the reference of
 * its stored PDF, which US-34 keeps in {@code INGRESSO.qr_token} and {@code INGRESSO.pdf_ref}.
 */
public record DocumentoIngresso(String qrToken, String pdfRef) {

  /** Requires both fields. */
  public DocumentoIngresso {
    Objects.requireNonNull(qrToken, "qrToken");
    Objects.requireNonNull(pdfRef, "pdfRef");
  }

  /** The reference of the PDF of a ticket: the file name, relative to the storage directory. */
  public static String pdfRefDe(UUID ingressoId) {
    return Objects.requireNonNull(ingressoId, "ingressoId") + ".pdf";
  }
}
