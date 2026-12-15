package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The end of a reservation applied to its order once per message (US-32, design D2 and D3). */
class EncerramentoReservaServiceTest {

  static final String TOPIC = "inventario.reservas";

  final EventoProcessadoRepository eventosProcessados = mock(EventoProcessadoRepository.class);
  final PedidoRepository pedidos = mock(PedidoRepository.class);
  final PedidoService pedidoService = mock(PedidoService.class);
  final EncerramentoReservaService service =
      new EncerramentoReservaService(
          eventosProcessados, pedidos, pedidoService, Clock.fixed(Fixtures.NOW, ZoneOffset.UTC));

  final UUID reserva = UUID.randomUUID();
  final UUID pedido = UUID.randomUUID();
  final String eventId = UUID.randomUUID().toString();

  @Test
  void newMessageIsRecordedAndAppliedToTheOrderOfTheReservation() {
    when(eventosProcessados.registrarSeNovo("checkout", eventId, TOPIC, Fixtures.NOW))
        .thenReturn(true);
    when(pedidos.findIdByReservaId(reserva)).thenReturn(Optional.of(pedido));
    TransicaoPedido transicao = transicao(MotivoTransicao.RESERVA_CANCELADA, true);
    when(pedidoService.transicionar(pedido, MotivoTransicao.RESERVA_CANCELADA))
        .thenReturn(transicao);

    Optional<TransicaoPedido> resultado =
        service.encerrar(eventId, TOPIC, reserva, MotivoTransicao.RESERVA_CANCELADA);

    assertThat(resultado).contains(transicao);
    verify(eventosProcessados).registrarSeNovo("checkout", eventId, TOPIC, Fixtures.NOW);
  }

  @Test
  void repeatedMessageHasNoEffect() {
    when(eventosProcessados.registrarSeNovo(any(), any(), any(), any())).thenReturn(false);

    Optional<TransicaoPedido> resultado =
        service.encerrar(eventId, TOPIC, reserva, MotivoTransicao.RESERVA_EXPIRADA);

    assertThat(resultado).isEmpty();
    verifyNoInteractions(pedidos, pedidoService);
  }

  @Test
  void reservationWithoutOrderIsRecordedWithoutEffect() {
    when(eventosProcessados.registrarSeNovo(any(), any(), any(), any())).thenReturn(true);
    when(pedidos.findIdByReservaId(reserva)).thenReturn(Optional.empty());

    Optional<TransicaoPedido> resultado =
        service.encerrar(eventId, TOPIC, reserva, MotivoTransicao.RESERVA_EXPIRADA);

    assertThat(resultado).isEmpty();
    verify(eventosProcessados).registrarSeNovo("checkout", eventId, TOPIC, Fixtures.NOW);
    verifyNoInteractions(pedidoService);
  }

  @Test
  void rejectedTransitionIsReturnedAsIs() {
    when(eventosProcessados.registrarSeNovo(any(), any(), any(), any())).thenReturn(true);
    when(pedidos.findIdByReservaId(reserva)).thenReturn(Optional.of(pedido));
    TransicaoPedido rejeitada = transicao(MotivoTransicao.RESERVA_EXPIRADA, false);
    when(pedidoService.transicionar(pedido, MotivoTransicao.RESERVA_EXPIRADA))
        .thenReturn(rejeitada);

    assertThat(service.encerrar(eventId, TOPIC, reserva, MotivoTransicao.RESERVA_EXPIRADA))
        .hasValueSatisfying(transicao -> assertThat(transicao.aceita()).isFalse());
  }

  private TransicaoPedido transicao(MotivoTransicao motivo, boolean aceita) {
    return new TransicaoPedido(
        UUID.randomUUID(),
        pedido,
        aceita ? EstadoPedido.RESERVADO : EstadoPedido.PAGO,
        motivo.destino(),
        aceita,
        motivo,
        Fixtures.NOW);
  }
}
