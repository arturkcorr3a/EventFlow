package br.pucrs.eventflow.checkout.application;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The payment webhook of the gateway, already authenticated (US-30; contract in the README of the
 * payment simulator, "Webhook").
 *
 * @param webhookId stable id of the notification, the same in every delivery (design D6)
 * @param transacaoId the charge in the gateway
 * @param referencia the id of the payment attempt sent with the charge
 * @param estado {@code APROVADO} or {@code RECUSADO}
 * @param motivo the reason of a refusal; null on approval
 */
public record NotificacaoPagamento(
    String webhookId,
    String transacaoId,
    String referencia,
    Resultado estado,
    String motivo,
    BigDecimal valor,
    Instant ocorridoEm) {

  /** Requires the id of the notification, a result and a way to find the attempt. */
  public NotificacaoPagamento {
    if (webhookId == null || webhookId.isBlank()) {
      throw new IllegalArgumentException("webhookId is required");
    }
    if (estado == null) {
      throw new IllegalArgumentException("estado is required");
    }
    if (transacaoId == null || transacaoId.isBlank()) {
      throw new IllegalArgumentException("transacaoId is required");
    }
  }

  /** The result announced by the gateway. */
  public enum Resultado {
    APROVADO,
    RECUSADO
  }
}
