package br.pucrs.eventflow.simulador.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.simulador.WebhookReceiver;
import br.pucrs.eventflow.simulador.application.WebhookSender.DeliveryResult;
import br.pucrs.eventflow.simulador.application.WebhookSettings;
import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import br.pucrs.eventflow.simulador.domain.MotivoRecusa;
import br.pucrs.eventflow.simulador.domain.NotificacaoPagamento;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Delivery of one webhook over HTTP. */
class HttpWebhookSenderTest {

  static final String SECRET = "segredo-de-teste-com-mais-de-32-bytes";

  private final JsonMapper json = JsonMapper.builder().build();
  private final WebhookSettings settings =
      new WebhookSettings(Duration.ofMillis(500), Duration.ZERO, 1);
  private final HttpWebhookSender sender =
      new HttpWebhookSender(
          HttpClient.newBuilder().connectTimeout(settings.timeout()).build(),
          json,
          settings,
          new WebhookSigner(SECRET));
  private final WebhookReceiver receiver;
  private final NotificacaoPagamento notificacao =
      new NotificacaoPagamento(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "pag-1",
          EstadoCobranca.RECUSADO,
          MotivoRecusa.SALDO_INSUFICIENTE,
          new BigDecimal("150.00"),
          Instant.parse("2026-12-01T12:00:00Z"));

  HttpWebhookSenderTest() throws Exception {
    receiver = new WebhookReceiver();
  }

  @AfterEach
  void stop() {
    receiver.close();
  }

  @Test
  void postsTheNotificationWithItsHeaders() {
    URI endpoint = receiver.newEndpoint();

    DeliveryResult result = sender.send(endpoint, notificacao, 3);

    assertThat(result).isEqualTo(new DeliveryResult(200, true));
    WebhookReceiver.Received received = receiver.receivedBy(endpoint).getFirst();
    assertThat(received.webhookId()).isEqualTo(notificacao.webhookId().toString());
    assertThat(received.attempt()).isEqualTo("3");
    JsonNode body = json.readTree(received.body());
    assertThat(body.path("webhookId").asString()).isEqualTo(notificacao.webhookId().toString());
    assertThat(body.path("transacaoId").asString()).isEqualTo(notificacao.transacaoId().toString());
    assertThat(body.path("referencia").asString()).isEqualTo("pag-1");
    assertThat(body.path("estado").asString()).isEqualTo("RECUSADO");
    assertThat(body.path("motivo").asString()).isEqualTo("SALDO_INSUFICIENTE");
    assertThat(body.path("valor").decimalValue()).isEqualByComparingTo("150.00");
    assertThat(body.path("ocorridoEm").asString()).isEqualTo("2026-12-01T12:00:00Z");
  }

  @Test
  void signatureIsTheHmacOfTheBodyReceived() throws Exception {
    URI endpoint = receiver.newEndpoint();

    sender.send(endpoint, notificacao, 1);

    WebhookReceiver.Received received = receiver.receivedBy(endpoint).getFirst();
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String expected =
        "sha256="
            + HexFormat.of()
                .formatHex(mac.doFinal(received.body().getBytes(StandardCharsets.UTF_8)));
    assertThat(received.signature()).isEqualTo(expected);
  }

  @Test
  void everyDeliveryHasTheSameBody() {
    URI endpoint = receiver.newEndpoint();

    sender.send(endpoint, notificacao, 1);
    sender.send(endpoint, notificacao, 2);

    assertThat(receiver.receivedBy(endpoint))
        .extracting(WebhookReceiver.Received::body)
        .containsOnly(sender.body(notificacao))
        .hasSize(2);
    assertThat(receiver.receivedBy(endpoint))
        .extracting(WebhookReceiver.Received::signature)
        .doesNotContainNull()
        .containsOnly(receiver.receivedBy(endpoint).getFirst().signature());
  }

  @Test
  void approvedNotificationHasNullReason() {
    NotificacaoPagamento aprovada =
        new NotificacaoPagamento(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "pag-2",
            EstadoCobranca.APROVADO,
            null,
            BigDecimal.TEN,
            Instant.now());

    JsonNode body = json.readTree(sender.body(aprovada));

    assertThat(body.has("motivo")).isTrue();
    assertThat(body.path("motivo").isNull()).isTrue();
  }

  @Test
  void errorStatusIsNotDelivered() {
    assertThat(sender.send(receiver.newEndpoint(503), notificacao, 1))
        .isEqualTo(new DeliveryResult(503, false));
  }

  @Test
  void refusedConnectionHasNoStatus() {
    URI closed = receiver.newEndpoint();
    receiver.close();

    assertThat(sender.send(closed, notificacao, 1)).isEqualTo(new DeliveryResult(null, false));
  }

  @Test
  void slowReceiverTimesOut() {
    URI endpoint = receiver.newEndpoint();
    receiver.delay(endpoint, 2_000);

    assertThat(sender.send(endpoint, notificacao, 1)).isEqualTo(new DeliveryResult(null, false));
  }
}
