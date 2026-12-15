package br.pucrs.eventflow.simulador.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Life cycle of a charge and its frozen webhook notification. */
class CobrancaTest {

  private static final Instant CRIADA = Instant.parse("2026-12-01T12:00:00Z");
  private static final Instant CONCLUIDA = Instant.parse("2026-12-01T12:00:01Z");
  private static final DadosCobranca DADOS =
      DadosCobranca.validar(
          "pag-1", new BigDecimal("99.90"), CartoesTeste.RECUSADO, "https://example.test/hook");

  private final UUID transacaoId = UUID.randomUUID();
  private final UUID webhookId = UUID.randomUUID();

  @Test
  void startsPendingWithoutReasonNorDeliveries() {
    Cobranca cobranca = cobranca(Cenario.RECUSADO_CARTAO);

    assertThat(cobranca.estado()).isEqualTo(EstadoCobranca.PENDENTE);
    assertThat(cobranca.motivo()).isEmpty();
    assertThat(cobranca.concluidaEm()).isEmpty();
    assertThat(cobranca.tentativas()).isZero();
    assertThat(cobranca.entregue()).isFalse();
    assertThat(cobranca.ultimoStatusHttp()).isEmpty();
    assertThat(cobranca.transacaoId()).isEqualTo(transacaoId);
    assertThat(cobranca.webhookId()).isEqualTo(webhookId);
    assertThat(cobranca.referencia()).isEqualTo("pag-1");
    assertThat(cobranca.valor()).isEqualByComparingTo("99.90");
    assertThat(cobranca.cartaoFinal()).isEqualTo("0002");
    assertThat(cobranca.urlRetorno().getHost()).isEqualTo("example.test");
    assertThat(cobranca.criadaEm()).isEqualTo(CRIADA);
  }

  @Test
  void approvedChargeIsRefundedOnce() {
    Cobranca cobranca = cobranca(Cenario.APROVADO);
    cobranca.concluir(CONCLUIDA);
    Instant estorno = CONCLUIDA.plusSeconds(30);

    assertThat(cobranca.estornar(estorno)).isEqualTo(estorno);

    assertThat(cobranca.estado()).isEqualTo(EstadoCobranca.ESTORNADO);
    assertThat(cobranca.estornadaEm()).contains(estorno);
    // The webhook keeps announcing the approval.
    assertThat(cobranca.notificacaoConcluida().estado()).isEqualTo(EstadoCobranca.APROVADO);
    assertThatThrownBy(() -> cobranca.estornar(estorno.plusSeconds(1)))
        .isInstanceOf(CobrancaNaoEstornavelException.class);
  }

  @Test
  void onlyAnApprovedChargeIsRefundable() {
    Cobranca pendente = cobranca(Cenario.APROVADO);
    Cobranca recusada = cobranca(Cenario.RECUSADO_CARTAO);
    recusada.concluir(CONCLUIDA);

    assertThatThrownBy(() -> pendente.estornar(CONCLUIDA))
        .isInstanceOf(CobrancaNaoEstornavelException.class)
        .hasMessageContaining("PENDENTE");
    assertThatThrownBy(() -> recusada.estornar(CONCLUIDA))
        .isInstanceOf(CobrancaNaoEstornavelException.class)
        .hasMessageContaining("RECUSADO");
    assertThat(recusada.estornadaEm()).isEmpty();
  }

  @Test
  void concludingFreezesTheNotification() {
    Cobranca cobranca = cobranca(Cenario.RECUSADO_CARTAO);

    NotificacaoPagamento primeira = cobranca.concluir(CONCLUIDA);
    NotificacaoPagamento segunda = cobranca.concluir(CONCLUIDA.plusSeconds(60));

    assertThat(segunda).isSameAs(primeira);
    assertThat(primeira)
        .isEqualTo(
            new NotificacaoPagamento(
                webhookId,
                transacaoId,
                "pag-1",
                EstadoCobranca.RECUSADO,
                MotivoRecusa.CARTAO_RECUSADO,
                new BigDecimal("99.90"),
                CONCLUIDA));
    assertThat(cobranca.estado()).isEqualTo(EstadoCobranca.RECUSADO);
    assertThat(cobranca.motivo()).contains(MotivoRecusa.CARTAO_RECUSADO);
    assertThat(cobranca.concluidaEm()).contains(CONCLUIDA);
    assertThat(cobranca.notificacaoConcluida()).isSameAs(primeira);
  }

  @Test
  void approvedChargeHasNoReason() {
    Cobranca cobranca = cobranca(Cenario.ATRASO);

    assertThat(cobranca.concluir(CONCLUIDA).estado()).isEqualTo(EstadoCobranca.APROVADO);
    assertThat(cobranca.motivo()).isEmpty();
  }

  @Test
  void pendingChargeHasNoNotificationToResend() {
    Cobranca cobranca = cobranca(Cenario.APROVADO);

    assertThatThrownBy(cobranca::notificacaoConcluida)
        .isInstanceOf(CobrancaPendenteException.class)
        .hasMessageContaining(transacaoId.toString());
  }

  @Test
  void errorScenarioCreatesNoCharge() {
    assertThatThrownBy(() -> cobranca(Cenario.ERRO)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void countsAttemptsAndStaysDeliveredAfterOneSuccess() {
    Cobranca cobranca = cobranca(Cenario.APROVADO);

    assertThat(cobranca.proximaTentativa()).isEqualTo(1);
    cobranca.registrarEntrega(503, false);
    assertThat(cobranca.entregue()).isFalse();
    assertThat(cobranca.proximaTentativa()).isEqualTo(2);
    cobranca.registrarEntrega(200, true);
    assertThat(cobranca.proximaTentativa()).isEqualTo(3);
    cobranca.registrarEntrega(null, false);

    assertThat(cobranca.tentativas()).isEqualTo(3);
    assertThat(cobranca.entregue()).isTrue();
    assertThat(cobranca.ultimoStatusHttp()).isEmpty();
  }

  private Cobranca cobranca(Cenario cenario) {
    return Cobranca.criar(transacaoId, webhookId, DADOS, cenario, CRIADA);
  }
}
