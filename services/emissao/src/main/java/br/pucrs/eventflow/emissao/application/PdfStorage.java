package br.pucrs.eventflow.emissao.application;

/**
 * Where the PDFs of the tickets are kept, by their {@code pdf_ref} (US-35, design D5). A stored PDF
 * is never overwritten.
 */
public interface PdfStorage {

  /** Whether a PDF is stored under {@code pdfRef}. */
  boolean exists(String pdfRef);

  /**
   * Stores {@code pdf} under {@code pdfRef} atomically, unless a PDF is already stored there.
   *
   * @return whether this call stored it
   */
  boolean storeIfAbsent(String pdfRef, byte[] pdf);

  /** The bytes stored under {@code pdfRef}, for the receipt e-mail of US-36. */
  byte[] read(String pdfRef);
}
