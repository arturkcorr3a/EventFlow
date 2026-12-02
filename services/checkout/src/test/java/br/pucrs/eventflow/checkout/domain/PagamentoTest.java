package br.pucrs.eventflow.checkout.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Life cycle of a payment attempt (US-30). */
class PagamentoTest {

  static final Instant INICIO = Instant.parse("2026-12-02T12:00:00Z");
  static final Instant DEPOIS = INICIO.plusSeconds(2);

  final UUID pedido = UUID.randomUUID();
  final Pagamento pendente = Pagamento.iniciar(pedido, new BigDecimal("370.00"), INICIO);

  @Test
  void startsPendingWithoutCharge() {
    assertThat(pendente.estado()).isEqualTo(EstadoPagamento.PENDENTE);
    assertThat(pendente.isPendente()).isTrue();
    assertThat(pendente.pedidoId()).isEqualTo(pedido);
    assertThat(pendente.valor()).isEqualByComparingTo("370.00");
    assertThat(pendente.gatewayTransacaoId()).isNull();
    assertThat(pendente.iniciadoEm()).isEqualTo(INICIO);
    assertThat(pendente.concluidoEm()).isNull();
  }

  @Test
  void chargeIdIsKeptOnce() {
    Pagamento comTransacao = pendente.comTransacao("t-1");

    assertThat(comTransacao.gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(comTransacao.comTransacao("t-1")).isEqualTo(comTransacao);
    assertThat(comTransacao.comTransacao(null)).isEqualTo(comTransacao);
    assertThat(comTransacao.estado()).isEqualTo(EstadoPagamento.PENDENTE);
    assertThatThrownBy(() -> comTransacao.comTransacao("t-2"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void approvalConcludesThePendingAttempt() {
    Pagamento aprovado = pendente.aprovar("t-1", DEPOIS);

    assertThat(aprovado.estado()).isEqualTo(EstadoPagamento.APROVADO);
    assertThat(aprovado.gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(aprovado.concluidoEm()).isEqualTo(DEPOIS);
    assertThat(aprovado.isPendente()).isFalse();
    assertThatThrownBy(() -> aprovado.aprovar("t-1", DEPOIS))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void refusalKeepsItsReason() {
    Pagamento recusado = pendente.recusar("t-1", "CARTAO_RECUSADO", DEPOIS);

    assertThat(recusado.estado()).isEqualTo(EstadoPagamento.RECUSADO);
    assertThat(recusado.motivoRecusa()).isEqualTo("CARTAO_RECUSADO");
    assertThat(recusado.gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(recusado.concluidoEm()).isEqualTo(DEPOIS);
  }

  @Test
  void failureConcludesWithoutCharge() {
    Pagamento falha = pendente.falhar(DEPOIS);

    assertThat(falha.estado()).isEqualTo(EstadoPagamento.FALHA);
    assertThat(falha.gatewayTransacaoId()).isNull();
    assertThatThrownBy(() -> falha.falhar(DEPOIS)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void lateApprovalWaitsForItsRefund() {
    Pagamento estornoPendente = pendente.exigirEstorno("t-1", DEPOIS);

    assertThat(estornoPendente.estado()).isEqualTo(EstadoPagamento.ESTORNO_PENDENTE);
    assertThat(estornoPendente.gatewayTransacaoId()).isEqualTo("t-1");

    Pagamento estornado = estornoPendente.estornar(DEPOIS.plusSeconds(10));

    assertThat(estornado.estado()).isEqualTo(EstadoPagamento.ESTORNADO);
    assertThat(estornado.estornadoEm()).isEqualTo(DEPOIS.plusSeconds(10));
    assertThat(estornado.concluidoEm()).isEqualTo(DEPOIS);
  }

  @Test
  void approvalOfFailedAttemptIsRefunded() {
    Pagamento falha = pendente.falhar(DEPOIS);

    assertThat(falha.exigirEstorno("t-9", DEPOIS).estado())
        .isEqualTo(EstadoPagamento.ESTORNO_PENDENTE);
  }

  @Test
  void refundNeedsChargeAndOpenAttempt() {
    assertThatThrownBy(() -> pendente.exigirEstorno(null, DEPOIS))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> pendente.aprovar("t", DEPOIS).exigirEstorno("t", DEPOIS))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> pendente.estornar(DEPOIS)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void amountCannotBeNegative() {
    assertThatThrownBy(() -> Pagamento.iniciar(pedido, new BigDecimal("-1"), INICIO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
