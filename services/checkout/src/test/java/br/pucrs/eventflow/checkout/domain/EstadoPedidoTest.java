package br.pucrs.eventflow.checkout.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The states of an order and the table of allowed transitions (US-27, design D1). */
class EstadoPedidoTest {

  @Test
  void theFiveStatesOfTheStory() {
    assertThat(EstadoPedido.values())
        .containsExactly(
            EstadoPedido.CRIADO,
            EstadoPedido.RESERVADO,
            EstadoPedido.AGUARDANDO,
            EstadoPedido.PAGO,
            EstadoPedido.EXPIRADO);
  }

  @Test
  void onlyPagoAndExpiradoAreFinal() {
    Set<EstadoPedido> finais = EnumSet.noneOf(EstadoPedido.class);
    for (EstadoPedido estado : EstadoPedido.values()) {
      if (estado.isFinal()) {
        finais.add(estado);
      }
    }

    assertThat(finais).containsExactlyInAnyOrder(EstadoPedido.PAGO, EstadoPedido.EXPIRADO);
  }

  @Test
  void eachReasonHasOneTargetAndItsOrigins() {
    assertTransition(
        MotivoTransicao.RESERVA_CONFIRMADA, EstadoPedido.RESERVADO, EstadoPedido.CRIADO);
    assertTransition(
        MotivoTransicao.PAGAMENTO_INICIADO, EstadoPedido.AGUARDANDO, EstadoPedido.RESERVADO);
    assertTransition(
        MotivoTransicao.PAGAMENTO_APROVADO, EstadoPedido.PAGO, EstadoPedido.AGUARDANDO);
    assertTransition(
        MotivoTransicao.PAGAMENTO_RECUSADO, EstadoPedido.RESERVADO, EstadoPedido.AGUARDANDO);
    assertTransition(
        MotivoTransicao.PAGAMENTO_FALHOU, EstadoPedido.RESERVADO, EstadoPedido.AGUARDANDO);
    assertTransition(
        MotivoTransicao.RESERVA_EXPIRADA,
        EstadoPedido.EXPIRADO,
        EstadoPedido.RESERVADO,
        EstadoPedido.AGUARDANDO);
    assertTransition(
        MotivoTransicao.RESERVA_CANCELADA,
        EstadoPedido.EXPIRADO,
        EstadoPedido.RESERVADO,
        EstadoPedido.AGUARDANDO);
  }

  private static void assertTransition(
      MotivoTransicao motivo, EstadoPedido destino, EstadoPedido... origens) {
    assertThat(motivo.destino()).as(motivo.name()).isEqualTo(destino);
    Set<EstadoPedido> permitidas = EnumSet.noneOf(EstadoPedido.class);
    for (EstadoPedido estado : EstadoPedido.values()) {
      if (motivo.permiteOrigem(estado)) {
        permitidas.add(estado);
      }
    }
    assertThat(permitidas).as(motivo.name()).containsExactlyInAnyOrder(origens);
  }
}
