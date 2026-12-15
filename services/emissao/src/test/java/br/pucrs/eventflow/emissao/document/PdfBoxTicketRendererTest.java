package br.pucrs.eventflow.emissao.document;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/**
 * Requirements "Conteúdo do PDF do ingresso" and "Carimbo de tempo da emissão" of the ingresso-pdf
 * spec (US-35).
 */
class PdfBoxTicketRendererTest {

  static final UUID INGRESSO = UUID.fromString("3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b");
  static final UUID EVENTO = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
  static final Instant EMITIDO = Instant.parse("2026-12-01T15:30:05Z");

  private final PdfBoxTicketRenderer renderer = new PdfBoxTicketRenderer();
  private final JwsTicketTokenSigner signer =
      new JwsTicketTokenSigner(JwsTicketTokenSignerTest.KEY);

  static DadosIngresso ticket(String assento, String titular) {
    return new DadosIngresso(
        INGRESSO,
        "7K3M-Q9TB-2XHR",
        EVENTO,
        "Festival de Verão",
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        "Cadeira Inferior",
        assento,
        titular,
        EMITIDO);
  }

  @Test
  void numberedSectorTicketHasEveryField() throws IOException {
    DadosIngresso dados = ticket("Fila C, assento 12", "Maria Silva");

    try (PDDocument pdf = load(renderer.render(dados, signer.sign(dados.claims())))) {
      assertThat(pdf.getNumberOfPages()).isEqualTo(1);
      assertThat(text(pdf))
          .contains("Festival de Verão")
          .contains("15/01/2027 19:00")
          .contains("Arena Porto Alegre")
          .contains("Cadeira Inferior")
          .contains("Fila C, assento 12")
          .contains("Maria Silva")
          .contains("7K3M-Q9TB-2XHR")
          .doesNotContain(PdfBoxTicketRenderer.PISTA);
    }
  }

  @Test
  void standingSectorTicketSaysSo() throws IOException {
    DadosIngresso dados = ticket(null, "Maria Silva");

    try (PDDocument pdf = load(renderer.render(dados, signer.sign(dados.claims())))) {
      assertThat(text(pdf)).contains("Pista — sem assento marcado");
    }
  }

  @Test
  void timeStampIsInTheDocumentAndInItsMetadata() throws IOException {
    DadosIngresso dados = ticket("Fila C, assento 12", "Maria Silva");

    try (PDDocument pdf = load(renderer.render(dados, signer.sign(dados.claims())))) {
      assertThat(text(pdf))
          .contains("Emitido em 01/12/2026 12:30:05 (horário de Brasília)")
          .contains("2026-12-01T15:30:05Z");
      assertThat(pdf.getDocumentInformation().getCreationDate().toInstant()).isEqualTo(EMITIDO);
    }
  }

  @Test
  void qrCodeReadFromThePageIsTheSignedToken() throws Exception {
    DadosIngresso dados = ticket("Fila C, assento 12", "Maria Silva");
    String token = signer.sign(dados.claims());

    try (PDDocument pdf = load(renderer.render(dados, token))) {
      String read = readQrCode(new PDFRenderer(pdf).renderImageWithDPI(0, 200));

      assertThat(read).isEqualTo(token);
      assertThat(signer.verify(read)).contains(dados.claims());
    }
  }

  @Test
  void charactersOutOfTheFontDoNotFailTheIssue() throws IOException {
    DadosIngresso dados = ticket("Fila C, assento 12", "Maria 🎉 Silva\tJr.");

    try (PDDocument pdf = load(renderer.render(dados, signer.sign(dados.claims())))) {
      assertThat(text(pdf)).contains("Maria ? Silva Jr.");
    }
  }

  @Test
  void longTextIsWrappedInsteadOfCut() throws IOException {
    String longName =
        "Festival Internacional de Música Eletrônica e Artes Visuais ".repeat(3).strip();
    DadosIngresso dados =
        new DadosIngresso(
            INGRESSO,
            "7K3M-Q9TB-2XHR",
            EVENTO,
            longName,
            Instant.parse("2027-01-15T22:00:00Z"),
            "Arena Porto Alegre",
            "Cadeira Inferior",
            "Fila C, assento 12",
            "Maria Silva",
            EMITIDO);

    try (PDDocument pdf = load(renderer.render(dados, signer.sign(dados.claims())))) {
      assertThat(text(pdf).replaceAll("\\s+", " ")).contains(longName);
    }
  }

  static PDDocument load(byte[] bytes) throws IOException {
    return Loader.loadPDF(bytes);
  }

  static String text(PDDocument pdf) throws IOException {
    return new PDFTextStripper().getText(pdf);
  }

  static String readQrCode(BufferedImage page) throws Exception {
    int[] pixels = page.getRGB(0, 0, page.getWidth(), page.getHeight(), null, 0, page.getWidth());
    BinaryBitmap bitmap =
        new BinaryBitmap(
            new HybridBinarizer(new RGBLuminanceSource(page.getWidth(), page.getHeight(), pixels)));
    return new QRCodeReader()
        .decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE))
        .getText();
  }
}
