package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import br.pucrs.eventflow.emissao.domain.DocumentoIngresso;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The document of an issued ticket (US-35): the signed token of its QR Code and its stored PDF.
 *
 * <p>US-34 calls it for each ticket it issues from {@code order.paid} and keeps the result in
 * {@code INGRESSO}. It can be called again for the same ticket, as when a message is processed
 * twice: the token comes out the same and a stored PDF is never generated again (design D1).
 */
@Service
public class DocumentoIngressoService {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentoIngressoService.class);

  private final TicketTokenSigner signer;
  private final TicketPdfRenderer renderer;
  private final PdfStorage storage;

  /** Creates the use case over the token signer, the PDF renderer and the PDF storage. */
  public DocumentoIngressoService(
      TicketTokenSigner signer, TicketPdfRenderer renderer, PdfStorage storage) {
    this.signer = signer;
    this.renderer = renderer;
    this.storage = storage;
  }

  /** The token and the PDF reference of the ticket, generating and storing the PDF if needed. */
  public DocumentoIngresso gerar(DadosIngresso dados) {
    String qrToken = signer.sign(dados.claims());
    String pdfRef = DocumentoIngresso.pdfRefDe(dados.ingressoId());
    if (storage.exists(pdfRef)) {
      LOG.info("PDF of ticket {} already stored", dados.ingressoId());
    } else if (storage.storeIfAbsent(pdfRef, renderer.render(dados, qrToken))) {
      LOG.info("PDF of ticket {} stored as {}", dados.ingressoId(), pdfRef);
    }
    return new DocumentoIngresso(qrToken, pdfRef);
  }
}
