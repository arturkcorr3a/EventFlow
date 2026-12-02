package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.NotificacaoPagamento;
import java.net.URI;

/** Delivers one webhook to the callback URL of a charge. */
public interface WebhookSender {

  /**
   * Posts the notification once; never throws for network failures.
   *
   * @param attempt number sent in the {@code X-Webhook-Tentativa} header
   */
  DeliveryResult send(URI url, NotificacaoPagamento notificacao, int attempt);

  /**
   * Outcome of one delivery.
   *
   * @param statusHttp status answered by the receiver, or {@code null} when there was no answer
   *     (connection refused or timeout)
   * @param delivered whether the receiver answered 2xx
   */
  record DeliveryResult(Integer statusHttp, boolean delivered) {}
}
