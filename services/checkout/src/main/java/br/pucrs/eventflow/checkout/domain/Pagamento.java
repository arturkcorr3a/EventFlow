package br.pucrs.eventflow.checkout.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One payment attempt of an order (US-30). An order may have several attempts: a refused or failed
 * one lets the customer try again. The id is also the {@code Idempotency-Key} and the {@code
 * referencia} of the charge in the gateway (design D6 and D8). Immutable: each change returns a new
 * attempt, and an invalid change throws.
 *
 * @param gatewayTransacaoId the charge in the gateway; null until it answers or its webhook arrives
 * @param motivoRecusa why the gateway declined; null otherwise
 * @param concluidoEm when the result (approval, refusal, failure) was applied; null while PENDENTE
 * @param estornadoEm when the refund was confirmed; null otherwise
 */
public record Pagamento(
    UUID id,
    UUID pedidoId,
    EstadoPagamento estado,
    BigDecimal valor,
    String gatewayTransacaoId,
    String motivoRecusa,
    Instant iniciadoEm,
    Instant concluidoEm,
    Instant estornadoEm) {

  /** Requires the identity, the state, a non negative amount and the start. */
  public Pagamento {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(pedidoId, "pedidoId");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(valor, "valor");
    Objects.requireNonNull(iniciadoEm, "iniciadoEm");
    if (valor.signum() < 0) {
      throw new IllegalArgumentException("valor must not be negative");
    }
  }

  /** A new pending attempt for the total of an order. */
  public static Pagamento iniciar(UUID pedidoId, BigDecimal valor, Instant agora) {
    return new Pagamento(
        UUID.randomUUID(),
        pedidoId,
        EstadoPagamento.PENDENTE,
        valor,
        null,
        null,
        agora,
        null,
        null);
  }

  /** Whether the result of the gateway is still awaited. */
  public boolean isPendente() {
    return estado == EstadoPagamento.PENDENTE;
  }

  /**
   * The attempt with the id of its charge in the gateway, kept when it is already known. A
   * different id for the same attempt is an error of the gateway.
   */
  public Pagamento comTransacao(String transacaoId) {
    if (transacaoId == null || transacaoId.equals(gatewayTransacaoId)) {
      return this;
    }
    if (gatewayTransacaoId != null) {
      throw new IllegalStateException(
          "payment " + id + " already has the charge " + gatewayTransacaoId);
    }
    return with(estado, transacaoId, motivoRecusa, concluidoEm, estornadoEm);
  }

  /** The pending attempt approved by the gateway. */
  public Pagamento aprovar(String transacaoId, Instant agora) {
    exigir(EstadoPagamento.PENDENTE);
    return comTransacao(transacaoId).with(EstadoPagamento.APROVADO, agora);
  }

  /** The pending attempt declined by the gateway, with its reason. */
  public Pagamento recusar(String transacaoId, String motivo, Instant agora) {
    exigir(EstadoPagamento.PENDENTE);
    Pagamento recusado = comTransacao(transacaoId);
    return recusado.with(
        EstadoPagamento.RECUSADO, recusado.gatewayTransacaoId, motivo, agora, null);
  }

  /** The pending attempt whose charge failed: nothing was charged. */
  public Pagamento falhar(Instant agora) {
    exigir(EstadoPagamento.PENDENTE);
    return with(EstadoPagamento.FALHA, agora);
  }

  /**
   * An approval the order could not take (late, order expired, or an attempt already given up as
   * FALHA): the charge must be refunded (design D1.2 and D3).
   */
  public Pagamento exigirEstorno(String transacaoId, Instant agora) {
    if (estado != EstadoPagamento.PENDENTE && estado != EstadoPagamento.FALHA) {
      throw new IllegalStateException("payment " + id + " is " + estado + ", nothing to refund");
    }
    Pagamento aprovado = comTransacao(transacaoId);
    if (aprovado.gatewayTransacaoId == null) {
      throw new IllegalStateException("payment " + id + " has no charge to refund");
    }
    return aprovado.with(EstadoPagamento.ESTORNO_PENDENTE, agora);
  }

  /** The attempt whose refund the gateway confirmed. */
  public Pagamento estornar(Instant agora) {
    exigir(EstadoPagamento.ESTORNO_PENDENTE);
    return with(EstadoPagamento.ESTORNADO, gatewayTransacaoId, motivoRecusa, concluidoEm, agora);
  }

  private void exigir(EstadoPagamento esperado) {
    if (estado != esperado) {
      throw new IllegalStateException("payment " + id + " is " + estado + ", not " + esperado);
    }
  }

  private Pagamento with(EstadoPagamento novo, Instant concluido) {
    return with(novo, gatewayTransacaoId, motivoRecusa, concluido, estornadoEm);
  }

  private Pagamento with(
      EstadoPagamento novo, String transacao, String motivo, Instant concluido, Instant estornado) {
    return new Pagamento(
        id, pedidoId, novo, valor, transacao, motivo, iniciadoEm, concluido, estornado);
  }
}
