package br.pucrs.eventflow.emissao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.emissao.application.DocumentoIngressoService;
import br.pucrs.eventflow.emissao.application.PdfStorage;
import br.pucrs.eventflow.emissao.application.TicketTokenSigner;
import br.pucrs.eventflow.emissao.domain.CodigoIngresso;
import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import br.pucrs.eventflow.emissao.domain.DocumentoIngresso;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The ticket document of the ingresso-pdf spec (US-35) end to end, with the service started as in
 * production: the configured key, the PDF directory, the signer, the renderer and the storage.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class DocumentoIngressoIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();

  @AfterEach
  void stopServices() {
    contexts.forEach(ConfigurableApplicationContext::close);
  }

  @Test
  void documentIsGeneratedStoredAndReadable() throws Exception {
    Path pdfDirectory = ServiceTestSettings.newPdfDirectory();
    ConfigurableApplicationContext service =
        start(ServiceTestSettings.ticketArgs(ServiceTestSettings.TOKEN_SECRET, pdfDirectory));
    DadosIngresso dados = ticket();

    DocumentoIngresso documento = service.getBean(DocumentoIngressoService.class).gerar(dados);

    Path file = pdfDirectory.resolve(dados.ingressoId() + ".pdf");
    assertThat(documento.pdfRef()).isEqualTo(dados.ingressoId() + ".pdf");
    assertThat(Files.readAllBytes(file)).startsWith("%PDF-".getBytes());
    assertThat(service.getBean(PdfStorage.class).read(documento.pdfRef()))
        .isEqualTo(Files.readAllBytes(file));
    try (PDDocument pdf = Loader.loadPDF(Files.readAllBytes(file))) {
      assertThat(new PDFTextStripper().getText(pdf))
          .contains("Festival de Verão")
          .contains("Maria Silva")
          .contains(dados.codigo());
      String read = readQrCode(new PDFRenderer(pdf).renderImageWithDPI(0, 200));
      assertThat(read).isEqualTo(documento.qrToken());
      assertThat(service.getBean(TicketTokenSigner.class).verify(read)).contains(dados.claims());
    }
  }

  @Test
  void secondCallDoesNotGenerateThePdfAgain() throws Exception {
    Path pdfDirectory = ServiceTestSettings.newPdfDirectory();
    ConfigurableApplicationContext service =
        start(ServiceTestSettings.ticketArgs(ServiceTestSettings.TOKEN_SECRET, pdfDirectory));
    DocumentoIngressoService documentos = service.getBean(DocumentoIngressoService.class);
    DadosIngresso dados = ticket();
    DocumentoIngresso first = documentos.gerar(dados);
    Path file = pdfDirectory.resolve(first.pdfRef());
    byte[] content = Files.readAllBytes(file);
    FileTime modified = FileTime.fromMillis(1_000_000_000_000L);
    Files.setLastModifiedTime(file, modified);

    DocumentoIngresso second = documentos.gerar(dados);

    assertThat(second).isEqualTo(first);
    assertThat(Files.readAllBytes(file)).isEqualTo(content);
    assertThat(Files.getLastModifiedTime(file)).isEqualTo(modified);
  }

  @Test
  void serviceDoesNotStartWithAShortKey() {
    String shortKey = "k".repeat(31);

    assertThatThrownBy(
            () ->
                start(
                    ServiceTestSettings.ticketArgs(
                        shortKey, ServiceTestSettings.newPdfDirectory())))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("INGRESSO_TOKEN_SECRET")
                    .contains("32 bytes")
                    .doesNotContain(shortKey));
  }

  private ConfigurableApplicationContext start(List<String> ticketArgs) {
    List<String> args = new ArrayList<>();
    args.add("--DB_URL=" + PG.getJdbcUrl());
    args.add("--DB_USER=" + PG.getUsername());
    args.add("--DB_PASSWORD=" + PG.getPassword());
    args.add("--PORT=0");
    args.add("--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow");
    args.add("--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs");
    args.addAll(ticketArgs);
    args.addAll(ServiceTestSettings.withoutKafka());
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(EmissaoApplication.class).run(args.toArray(String[]::new));
    contexts.add(context);
    return context;
  }

  private static DadosIngresso ticket() {
    return new DadosIngresso(
        UUID.randomUUID(),
        CodigoIngresso.gerar(new SecureRandom()),
        UUID.randomUUID(),
        "Festival de Verão",
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        "Cadeira Inferior",
        "Fila C, assento 12",
        "Maria Silva",
        Instant.parse("2026-12-01T15:30:05Z"));
  }

  private static String readQrCode(BufferedImage page) throws Exception {
    int[] pixels = page.getRGB(0, 0, page.getWidth(), page.getHeight(), null, 0, page.getWidth());
    BinaryBitmap bitmap =
        new BinaryBitmap(
            new HybridBinarizer(new RGBLuminanceSource(page.getWidth(), page.getHeight(), pixels)));
    return new QRCodeReader()
        .decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE))
        .getText();
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
