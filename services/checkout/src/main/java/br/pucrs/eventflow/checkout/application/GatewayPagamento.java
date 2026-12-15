package br.pucrs.eventflow.checkout.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The payment gateway (outbound port, US-30): charges and refunds. The adapter applies the timeout
 * and the circuit breaker; the result of a charge comes later by webhook (design D8 and D11).
 */
public interface GatewayPagamento {

  /**
   * Whether the circuit breaker lets a charge through now. Checked before anything is stored, so
   * that an open circuit refuses the payment without a transition (design D8, step 3).
   */
  boolean aceitaChamadas();

  /** Asks the gateway to charge; never throws for a failure of the gateway. */
  ResultadoCobranca cobrar(Cobranca cobranca);

  /**
   * Asks the gateway to refund a charge, under a stable {@code Idempotency-Key} (design D3).
   *
   * @return whether the gateway confirmed the refund
   */
  boolean estornar(String transacaoId, String idempotencyKey);

  /**
   * A charge request. The card number only travels to the gateway; it is not stored nor logged.
   *
   * @param pagamentoId the attempt: {@code Idempotency-Key} and {@code referencia} of the charge
   */
  record Cobranca(UUID pagamentoId, BigDecimal valor, String numeroCartao) {

    @Override
    public String toString() {
      return "Cobranca[pagamentoId=" + pagamentoId + ", valor=" + valor + "]";
    }
  }

  /** What the gateway answered to a charge. */
  sealed interface ResultadoCobranca permits Aceita, SemResposta, Falhou, NaoEnviada {}

  /** The gateway accepted the charge; the result comes by webhook. */
  record Aceita(String transacaoId) implements ResultadoCobranca {}

  /** No answer within the timeout: the charge may or may not exist, the webhook will tell. */
  record SemResposta(String detalhe) implements ResultadoCobranca {}

  /** The gateway answered an error ({@code 5xx}, or a {@code 4xx} refusal): nothing charged. */
  record Falhou(String detalhe) implements ResultadoCobranca {}

  /** The charge never reached the gateway (circuit open, connection refused or timed out). */
  record NaoEnviada(String detalhe) implements ResultadoCobranca {}
}
