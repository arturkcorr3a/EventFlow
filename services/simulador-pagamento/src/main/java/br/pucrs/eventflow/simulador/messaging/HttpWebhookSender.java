package br.pucrs.eventflow.simulador.messaging;

import br.pucrs.eventflow.simulador.application.WebhookSender;
import br.pucrs.eventflow.simulador.application.WebhookSettings;
import br.pucrs.eventflow.simulador.domain.NotificacaoPagamento;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Posts the webhook as JSON. The body depends only on the frozen notification, so every delivery of
 * a charge sends the same bytes; the attempt number goes only in a header.
 */
@Component
public class HttpWebhookSender implements WebhookSender {

  /** Header with the stable identifier of the notification, also present in the body. */
  public static final String WEBHOOK_ID_HEADER = "X-Webhook-Id";

  /** Header with the number of the delivery, starting at 1. */
  public static final String ATTEMPT_HEADER = "X-Webhook-Tentativa";

  private static final Logger LOG = LoggerFactory.getLogger(HttpWebhookSender.class);

  private final HttpClient http;
  private final JsonMapper json;
  private final WebhookSettings settings;

  /** Creates the sender with the HTTP client, the JSON mapper and the timeout. */
  public HttpWebhookSender(HttpClient http, JsonMapper json, WebhookSettings settings) {
    this.http = http;
    this.json = json;
    this.settings = settings;
  }

  @Override
  public DeliveryResult send(URI url, NotificacaoPagamento notificacao, int attempt) {
    HttpRequest request =
        HttpRequest.newBuilder(url)
            .timeout(settings.timeout())
            .header("Content-Type", "application/json")
            .header(WEBHOOK_ID_HEADER, notificacao.webhookId().toString())
            .header(ATTEMPT_HEADER, Integer.toString(attempt))
            .POST(HttpRequest.BodyPublishers.ofString(body(notificacao)))
            .build();
    try {
      int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
      return new DeliveryResult(status, status >= 200 && status < 300);
    } catch (IOException e) {
      LOG.warn("Webhook {} to {} failed: {}", notificacao.webhookId(), url, e.toString());
      return new DeliveryResult(null, false);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return new DeliveryResult(null, false);
    }
  }

  /** JSON body of the webhook (README of the service, "Webhook"). */
  String body(NotificacaoPagamento notificacao) {
    return json.writeValueAsString(
        new Payload(
            notificacao.webhookId().toString(),
            notificacao.transacaoId().toString(),
            notificacao.referencia(),
            notificacao.estado().name(),
            notificacao.motivo() == null ? null : notificacao.motivo().name(),
            notificacao.valor(),
            notificacao.ocorridoEm().toString()));
  }

  /** Fields of the webhook body, in this order. */
  record Payload(
      String webhookId,
      String transacaoId,
      String referencia,
      String estado,
      String motivo,
      BigDecimal valor,
      String ocorridoEm) {}
}
