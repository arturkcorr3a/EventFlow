package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.DadosIngresso;

/** Draws the PDF of a ticket (US-35, design D3 and D4). */
public interface TicketPdfRenderer {

  /** The bytes of a one-page PDF with the data of the ticket and a QR Code of {@code qrToken}. */
  byte[] render(DadosIngresso dados, String qrToken);
}
