package br.pucrs.eventflow.simulador.application;

import java.util.UUID;

/**
 * Outcome of one webhook delivery, returned by a manual resend.
 *
 * @param webhookId stable identifier of the notification
 * @param tentativa number of this delivery
 * @param statusHttp status answered by the receiver, or {@code null} without answer
 * @param entregue whether the receiver answered 2xx
 */
public record EntregaWebhook(UUID webhookId, int tentativa, Integer statusHttp, boolean entregue) {}
