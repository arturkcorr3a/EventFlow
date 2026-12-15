package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.Cobranca;
import br.pucrs.eventflow.simulador.domain.NotificacaoPagamento;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the payment webhook: the first delivery after the configured delay, automatic attempts
 * while the receiver fails, and manual resends (design D5).
 */
public class WebhookDeliveryService {

  private static final Logger LOG = LoggerFactory.getLogger(WebhookDeliveryService.class);

  private final WebhookSender sender;
  private final ScheduledExecutorService scheduler;
  private final WebhookSettings settings;
  private final Clock clock;

  /** Creates the service with its sender, timer, settings and clock. */
  public WebhookDeliveryService(
      WebhookSender sender,
      ScheduledExecutorService scheduler,
      WebhookSettings settings,
      Clock clock) {
    this.sender = sender;
    this.scheduler = scheduler;
    this.settings = settings;
    this.clock = clock;
  }

  /** Schedules the first delivery, which concludes the charge. */
  public void schedule(Cobranca cobranca, Duration delay) {
    scheduleAttempt(cobranca, 1, delay);
  }

  /**
   * Delivers the notification of a concluded charge once more, right now.
   *
   * @throws br.pucrs.eventflow.simulador.domain.CobrancaPendenteException when the webhook was not
   *     sent yet
   */
  public EntregaWebhook resend(Cobranca cobranca) {
    return deliver(cobranca, cobranca.notificacaoConcluida());
  }

  private void scheduleAttempt(Cobranca cobranca, int automaticAttempt, Duration delay) {
    // The scheduler only keeps time: each delivery runs on its own virtual thread, so a slow
    // receiver does not delay the webhooks of other charges.
    scheduler.schedule(
        () ->
            Thread.ofVirtual()
                .name("webhook-delivery")
                .start(() -> attempt(cobranca, automaticAttempt)),
        delay.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  private void attempt(Cobranca cobranca, int automaticAttempt) {
    try {
      EntregaWebhook entrega = deliver(cobranca, cobranca.concluir(clock.instant()));
      if (!entrega.entregue() && automaticAttempt < settings.maxAttempts()) {
        scheduleAttempt(cobranca, automaticAttempt + 1, settings.retryInterval());
      } else if (!entrega.entregue()) {
        LOG.warn(
            "Webhook {} of charge {} not delivered after {} automatic attempts",
            cobranca.webhookId(),
            cobranca.transacaoId(),
            automaticAttempt);
      }
    } catch (RuntimeException e) {
      LOG.error("Webhook delivery of charge {} failed", cobranca.transacaoId(), e);
    }
  }

  private EntregaWebhook deliver(Cobranca cobranca, NotificacaoPagamento notificacao) {
    int tentativa = cobranca.proximaTentativa();
    WebhookSender.DeliveryResult result =
        sender.send(cobranca.urlRetorno(), notificacao, tentativa);
    cobranca.registrarEntrega(result.statusHttp(), result.delivered());
    LOG.info(
        "Webhook {} of charge {} attempt {}: estado={}, status={}, delivered={}",
        notificacao.webhookId(),
        cobranca.transacaoId(),
        tentativa,
        notificacao.estado(),
        result.statusHttp(),
        result.delivered());
    return new EntregaWebhook(
        notificacao.webhookId(), tentativa, result.statusHttp(), result.delivered());
  }
}
