package br.pucrs.eventflow.simulador.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Content of the payment webhook. Frozen when the charge is concluded, so every delivery of the
 * same charge carries the same identifier and the same body (design D5).
 *
 * @param webhookId stable identifier of the notification, the same in every delivery
 * @param transacaoId identifier of the charge ({@code gateway_transacao_id} in the Checkout)
 * @param referencia identifier sent by the caller when the charge was created
 * @param estado final state, approved or declined
 * @param motivo decline reason, or {@code null} when approved
 * @param valor amount of the charge
 * @param ocorridoEm instant the charge was concluded
 */
public record NotificacaoPagamento(
    UUID webhookId,
    UUID transacaoId,
    String referencia,
    EstadoCobranca estado,
    MotivoRecusa motivo,
    BigDecimal valor,
    Instant ocorridoEm) {}
