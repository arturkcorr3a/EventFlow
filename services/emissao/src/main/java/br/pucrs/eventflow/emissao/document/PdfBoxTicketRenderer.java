package br.pucrs.eventflow.emissao.document;

import br.pucrs.eventflow.emissao.application.TicketPdfRenderer;
import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Component;

/**
 * The PDF of a ticket (US-35, design D3 and D4): one A4 page with the event, its date and place,
 * the sector, the seat or a standing place, the holder, the code, a QR Code of the signed token and
 * the time stamp of issue in Brasília time and in UTC, also kept as the creation date of the
 * document.
 *
 * <p>Text is drawn in Helvetica, one of the standard PDF fonts, whose WinAnsi encoding covers
 * Portuguese; characters out of it (an emoji, for instance) are drawn as {@code ?} instead of
 * failing the issue.
 */
@Component
class PdfBoxTicketRenderer implements TicketPdfRenderer {

  /** Events take place in Brazil, and the event registration has no time zone (design D4). */
  static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");

  static final String PISTA = "Pista — sem assento marcado";

  private static final DateTimeFormatter EVENT_DATE =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(BRASILIA);
  private static final DateTimeFormatter ISSUE_DATE =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(BRASILIA);
  private static final DateTimeFormatter UTC = DateTimeFormatter.ISO_INSTANT;

  private static final float MARGIN = 50;
  private static final float QR_SIZE = 180;
  private static final float GAP = 20;
  private static final int QR_PIXELS_PER_MODULE = 8;

  @Override
  public byte[] render(DadosIngresso dados, String qrToken) {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage(PDRectangle.A4);
      document.addPage(page);
      Fonts fonts = new Fonts();
      PDImageXObject qrCode = LosslessFactory.createFromImage(document, qrImage(qrToken));
      qrCode.setInterpolate(false);
      try (PDPageContentStream content = new PDPageContentStream(document, page)) {
        draw(content, fonts, page.getMediaBox(), dados, qrCode);
      }
      describe(document.getDocumentInformation(), dados);
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      document.save(bytes);
      return bytes.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException("Could not render the ticket PDF", e);
    }
  }

  private static void draw(
      PDPageContentStream content,
      Fonts fonts,
      PDRectangle box,
      DadosIngresso dados,
      PDImageXObject qrCode)
      throws IOException {
    float width = box.getWidth() - 2 * MARGIN;
    float y = box.getHeight() - MARGIN;

    y = write(content, fonts.regular, 11, MARGIN, y, width, "EventFlow · Ingresso");
    y = write(content, fonts.bold, 22, MARGIN, y - 8, width, dados.eventoNome());

    float blockTop = y - 16;
    content.drawImage(qrCode, MARGIN + width - QR_SIZE, blockTop - QR_SIZE, QR_SIZE, QR_SIZE);

    float column = width - QR_SIZE - GAP;
    y = blockTop;
    y = field(content, fonts, y, column, "Data e hora", eventDate(dados.eventoDataHora()));
    y = field(content, fonts, y, column, "Local", dados.eventoLocal());
    y = field(content, fonts, y, column, "Setor", dados.setorNome());
    y =
        field(
            content, fonts, y, column, "Assento", dados.isPista() ? PISTA : dados.assentoRotulo());
    y = field(content, fonts, y, column, "Titular", dados.titularNome());
    y = write(content, fonts.bold, 10, MARGIN, y - 4, column, "Código do ingresso");
    write(content, fonts.bold, 18, MARGIN, y, column, dados.codigo());

    float footer = MARGIN + 40;
    footer =
        write(
            content,
            fonts.regular,
            10,
            MARGIN,
            footer,
            width,
            "Emitido em " + ISSUE_DATE.format(dados.emitidoEm()) + " (horário de Brasília)");
    footer =
        write(
            content,
            fonts.regular,
            10,
            MARGIN,
            footer,
            width,
            "Carimbo de tempo (UTC): " + UTC.format(dados.emitidoEm()));
    write(
        content,
        fonts.regular,
        8,
        MARGIN,
        footer,
        width,
        "Apresente o QR Code na entrada do evento. Ele é assinado e não pode ser alterado.");
  }

  private static String eventDate(Instant instant) {
    return EVENT_DATE.format(instant) + " (horário de Brasília)";
  }

  /** A label and its value below the previous field; returns the line after it. */
  private static float field(
      PDPageContentStream content, Fonts fonts, float y, float width, String label, String value)
      throws IOException {
    float next = write(content, fonts.bold, 10, MARGIN, y - 4, width, label);
    return write(content, fonts.regular, 13, MARGIN, next, width, value);
  }

  /**
   * Writes {@code text} from the baseline below {@code top}, wrapped to {@code width}; returns the
   * top of the next line.
   */
  private static float write(
      PDPageContentStream content,
      PDFont font,
      float size,
      float x,
      float top,
      float width,
      String text)
      throws IOException {
    float leading = size * 1.3f;
    float y = top;
    for (String line : wrap(font, size, width, drawable(font, text))) {
      y -= leading;
      content.beginText();
      content.setFont(font, size);
      content.newLineAtOffset(x, y);
      content.showText(line);
      content.endText();
    }
    return y;
  }

  /** {@code text} with control characters as spaces and characters the font lacks as {@code ?}. */
  static String drawable(PDFont font, String text) {
    StringBuilder drawable = new StringBuilder(text.length());
    text.codePoints()
        .forEach(
            codePoint -> {
              String character =
                  Character.isISOControl(codePoint) ? " " : Character.toString(codePoint);
              drawable.append(canEncode(font, character) ? character : "?");
            });
    return drawable.toString();
  }

  private static boolean canEncode(PDFont font, String character) {
    try {
      font.encode(character);
      return true;
    } catch (IllegalArgumentException | IOException e) {
      return false;
    }
  }

  /** Breaks {@code text} into lines no wider than {@code width}, splitting long words if needed. */
  private static List<String> wrap(PDFont font, float size, float width, String text)
      throws IOException {
    List<String> lines = new ArrayList<>();
    StringBuilder line = new StringBuilder();
    for (String word : text.strip().split("\\s+")) {
      String candidate = line.isEmpty() ? word : line + " " + word;
      if (width(font, size, candidate) <= width) {
        line.setLength(0);
        line.append(candidate);
        continue;
      }
      if (!line.isEmpty()) {
        lines.add(line.toString());
        line.setLength(0);
      }
      String rest = word;
      while (width(font, size, rest) > width) {
        int end = rest.length() - 1;
        while (end > 1 && width(font, size, rest.substring(0, end)) > width) {
          end--;
        }
        lines.add(rest.substring(0, end));
        rest = rest.substring(end);
      }
      line.append(rest);
    }
    if (!line.isEmpty() || lines.isEmpty()) {
      lines.add(line.toString());
    }
    return lines;
  }

  private static float width(PDFont font, float size, String text) throws IOException {
    return font.getStringWidth(text) / 1000 * size;
  }

  /** The QR Code of the token, error correction M and a quiet zone of 4 modules. */
  static BufferedImage qrImage(String qrToken) {
    BitMatrix matrix;
    try {
      matrix =
          new QRCodeWriter()
              .encode(
                  qrToken,
                  BarcodeFormat.QR_CODE,
                  0,
                  0,
                  Map.of(
                      EncodeHintType.ERROR_CORRECTION,
                      ErrorCorrectionLevel.M,
                      EncodeHintType.MARGIN,
                      4));
    } catch (WriterException e) {
      throw new IllegalArgumentException("The token does not fit in a QR Code", e);
    }
    int size = matrix.getWidth() * QR_PIXELS_PER_MODULE;
    BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY);
    for (int y = 0; y < size; y++) {
      for (int x = 0; x < size; x++) {
        boolean dark = matrix.get(x / QR_PIXELS_PER_MODULE, y / QR_PIXELS_PER_MODULE);
        image.setRGB(x, y, dark ? 0x000000 : 0xFFFFFF);
      }
    }
    return image;
  }

  private static void describe(PDDocumentInformation information, DadosIngresso dados) {
    Calendar issued = Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC));
    issued.setTimeInMillis(dados.emitidoEm().toEpochMilli());
    information.setCreationDate(issued);
    information.setTitle("Ingresso " + dados.codigo());
    information.setSubject(dados.eventoNome());
    information.setProducer("EventFlow");
  }

  /** The standard fonts of the document. */
  private static final class Fonts {
    final PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    final PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
  }
}
