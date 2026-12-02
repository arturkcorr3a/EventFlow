package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionOperations;

/** Orchestration of the creation and of the transitions of an order (US-27, design D2 to D6). */
@ExtendWith(OutputCaptureExtension.class)
class PedidoServiceTest {

  static final String TOKEN = "access-token";
  static final UUID RESERVA = UUID.randomUUID();
  static final UUID EVENTO = UUID.randomUUID();
  static final UUID SETOR_NUMERADO = UUID.randomUUID();
  static final UUID SETOR_PISTA = UUID.randomUUID();
  static final UUID ASSENTO = UUID.randomUUID();

  final PedidoRepository pedidos = mock(PedidoRepository.class);
  final OutboxRepository outbox = mock(OutboxRepository.class);
  final Inventario inventario = mock(Inventario.class);
  final PedidoService service =
      new PedidoService(
          pedidos,
          outbox,
          inventario,
          TransactionOperations.withoutTransaction(),
          Clock.fixed(Fixtures.NOW, ZoneOffset.UTC));

  // ---------------------------------------------------------------- creation

  @Test
  void orderIsCreatedConfirmedWithTheCopies() {
    when(inventario.findReserva(RESERVA, TOKEN)).thenReturn(reserva("ATIVA", 600));
    when(inventario.findEvento(EVENTO)).thenReturn(Optional.of(evento()));

    PedidoDetalhado criado = service.criar(Fixtures.cliente(), RESERVA, TOKEN);

    Pedido pedido = criado.pedido();
    assertThat(pedido.estado()).isEqualTo(EstadoPedido.RESERVADO);
    assertThat(pedido.reservaId()).isEqualTo(RESERVA);
    assertThat(pedido.cliente()).isEqualTo(Fixtures.cliente());
    assertThat(pedido.evento().nome()).isEqualTo("Festival de Verão");
    assertThat(pedido.expiraEm()).isEqualTo(Fixtures.NOW.plusSeconds(600));
    assertThat(pedido.valorTotal()).isEqualByComparingTo("370.00");
    assertThat(pedido.itens())
        .extracting(item -> item.setorNome())
        .containsExactly("Cadeira Inferior", "Pista");
    assertThat(pedido.itens().get(0).assentoId()).isEqualTo(ASSENTO);
    assertThat(criado.historico())
        .singleElement()
        .satisfies(
            transicao -> {
              assertThat(transicao.origem()).isEqualTo(EstadoPedido.CRIADO);
              assertThat(transicao.destino()).isEqualTo(EstadoPedido.RESERVADO);
              assertThat(transicao.aceita()).isTrue();
              assertThat(transicao.motivo()).isEqualTo(MotivoTransicao.RESERVA_CONFIRMADA);
            });

    InOrder order = inOrder(pedidos, outbox);
    order.verify(pedidos).insert(pedido);
    order.verify(pedidos).insertTransicao(criado.historico().get(0));
    ArgumentCaptor<NovaMensagem> mensagem = ArgumentCaptor.forClass(NovaMensagem.class);
    order.verify(outbox).registrar(mensagem.capture(), eq(Fixtures.NOW));
    assertThat(mensagem.getValue().tipoEvento()).isEqualTo("order.status-changed");
    assertThat(mensagem.getValue().payload())
        .containsEntry("estadoOrigem", "CRIADO")
        .containsEntry("estadoDestino", "RESERVADO");
  }

  @Test
  void secondOrderForTheReservationIsRefusedBeforeCallingTheInventario() {
    when(pedidos.existsByReservaId(RESERVA)).thenReturn(true);

    assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
        .isInstanceOf(PedidoJaExisteException.class);
    verifyNoInteractions(inventario, outbox);
  }

  @Test
  void reservationThatIsNotActiveIsRefused() {
    for (String estado : List.of("EXPIRADA", "CANCELADA", "CONFIRMADA")) {
      when(inventario.findReserva(RESERVA, TOKEN)).thenReturn(reserva(estado, 600));

      assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
          .as(estado)
          .isInstanceOf(ReservaIndisponivelException.class);
    }
    verify(pedidos, never()).insert(any());
    verifyNoInteractions(outbox);
  }

  @Test
  void reservationPastItsDeadlineIsRefused() {
    when(inventario.findReserva(RESERVA, TOKEN)).thenReturn(reserva("ATIVA", 0));

    assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
        .isInstanceOf(ReservaIndisponivelException.class);
    verify(pedidos, never()).insert(any());
  }

  @Test
  void eventOutOfTheCatalogIsRefused() {
    when(inventario.findReserva(RESERVA, TOKEN)).thenReturn(reserva("ATIVA", 600));
    when(inventario.findEvento(EVENTO)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
        .isInstanceOf(ReservaIndisponivelException.class);
    verify(pedidos, never()).insert(any());
  }

  @Test
  void sectorOutOfTheCatalogIsRefused() {
    when(inventario.findReserva(RESERVA, TOKEN)).thenReturn(reserva("ATIVA", 600));
    when(inventario.findEvento(EVENTO))
        .thenReturn(
            Optional.of(
                new Inventario.EventoInventario(
                    EVENTO,
                    "Festival de Verão",
                    Fixtures.NOW,
                    "Arena",
                    Map.of(SETOR_NUMERADO, "Cadeira Inferior"))));

    assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
        .isInstanceOf(ReservaIndisponivelException.class);
  }

  @Test
  void inventarioErrorsPropagateAndNothingIsWritten() {
    when(inventario.findReserva(RESERVA, TOKEN))
        .thenThrow(new InventarioIndisponivelException("down"));

    assertThatThrownBy(() -> service.criar(Fixtures.cliente(), RESERVA, TOKEN))
        .isInstanceOf(InventarioIndisponivelException.class);
    verify(pedidos, never()).insert(any());
    verifyNoInteractions(outbox);
  }

  // ---------------------------------------------------------------- reading

  @Test
  void ownerReadsTheOrderWithItsHistory() {
    Pedido pedido = Fixtures.pedido(EstadoPedido.RESERVADO);
    TransicaoPedido transicao =
        Fixtures.pedido(EstadoPedido.CRIADO)
            .aplicar(MotivoTransicao.RESERVA_CONFIRMADA, Fixtures.NOW)
            .transicao();
    when(pedidos.findById(pedido.id())).thenReturn(Optional.of(pedido));
    when(pedidos.findHistorico(pedido.id())).thenReturn(List.of(transicao));

    PedidoDetalhado detalhado = service.find(pedido.id(), Fixtures.CLIENTE);

    assertThat(detalhado.pedido()).isEqualTo(pedido);
    assertThat(detalhado.historico()).containsExactly(transicao);
  }

  @Test
  void otherUserDoesNotSeeTheOrder() {
    Pedido pedido = Fixtures.pedido(EstadoPedido.RESERVADO);
    when(pedidos.findById(pedido.id())).thenReturn(Optional.of(pedido));

    assertThatThrownBy(() -> service.find(pedido.id(), UUID.randomUUID()))
        .isInstanceOf(PedidoNaoEncontradoException.class);
  }

  @Test
  void historyShownToTheCustomerHasOnlyAcceptedTransitions() {
    Pedido pedido = Fixtures.pedido(EstadoPedido.RESERVADO);
    TransicaoPedido aceita =
        pedido.aplicar(MotivoTransicao.PAGAMENTO_INICIADO, Fixtures.NOW).transicao();
    TransicaoPedido rejeitada =
        pedido.aplicar(MotivoTransicao.PAGAMENTO_APROVADO, Fixtures.NOW).transicao();

    PedidoDetalhado detalhado = new PedidoDetalhado(pedido, List.of(aceita, rejeitada));

    assertThat(detalhado.transicoesAceitas()).containsExactly(aceita);
  }

  // ---------------------------------------------------------------- transitions

  @Test
  void acceptedTransitionChangesStateRecordsHistoryAndWritesTheEvent() {
    Pedido pedido = Fixtures.pedido(EstadoPedido.RESERVADO);
    when(pedidos.lockById(pedido.id())).thenReturn(Optional.of(pedido));

    TransicaoPedido transicao =
        service.transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_INICIADO);

    assertThat(transicao.aceita()).isTrue();
    assertThat(transicao.destino()).isEqualTo(EstadoPedido.AGUARDANDO);
    assertThat(transicao.ocorridoEm()).isEqualTo(Fixtures.NOW);
    ArgumentCaptor<Pedido> atualizado = ArgumentCaptor.forClass(Pedido.class);
    verify(pedidos).updateEstado(atualizado.capture());
    assertThat(atualizado.getValue().estado()).isEqualTo(EstadoPedido.AGUARDANDO);
    assertThat(atualizado.getValue().versao()).isEqualTo(pedido.versao());
    verify(pedidos).insertTransicao(transicao);
    ArgumentCaptor<NovaMensagem> mensagem = ArgumentCaptor.forClass(NovaMensagem.class);
    verify(outbox).registrar(mensagem.capture(), eq(Fixtures.NOW));
    assertThat(mensagem.getValue().tipoEvento()).isEqualTo("order.status-changed");
  }

  @Test
  void approvalWritesOrderPaid() {
    Pedido pedido = Fixtures.pedido(EstadoPedido.AGUARDANDO);
    when(pedidos.lockById(pedido.id())).thenReturn(Optional.of(pedido));

    service.transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_APROVADO);

    ArgumentCaptor<NovaMensagem> mensagem = ArgumentCaptor.forClass(NovaMensagem.class);
    verify(outbox).registrar(mensagem.capture(), eq(Fixtures.NOW));
    assertThat(mensagem.getValue().tipoEvento()).isEqualTo("order.paid");
  }

  @Test
  void rejectedTransitionIsRecordedAndLoggedWithoutChangeOrEvent(CapturedOutput output) {
    Pedido pedido = Fixtures.pedido(EstadoPedido.EXPIRADO);
    when(pedidos.lockById(pedido.id())).thenReturn(Optional.of(pedido));

    TransicaoPedido transicao =
        service.transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_APROVADO);

    assertThat(transicao.aceita()).isFalse();
    assertThat(transicao.origem()).isEqualTo(EstadoPedido.EXPIRADO);
    assertThat(transicao.destino()).isEqualTo(EstadoPedido.PAGO);
    verify(pedidos).insertTransicao(transicao);
    verify(pedidos, never()).updateEstado(any());
    verifyNoInteractions(outbox);
    assertThat(output.getOut())
        .contains("Rejected transition of order " + pedido.id() + " from EXPIRADO to PAGO");
  }

  @Test
  void missingOrderCannotChange() {
    UUID pedidoId = UUID.randomUUID();
    when(pedidos.lockById(pedidoId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.transicionar(pedidoId, MotivoTransicao.RESERVA_EXPIRADA))
        .isInstanceOf(PedidoNaoEncontradoException.class);
    verifyNoInteractions(outbox);
  }

  // ---------------------------------------------------------------- fixtures

  /** A reservation with a numbered seat and a standing place, expiring in {@code seconds}. */
  static Inventario.ReservaInventario reserva(String estado, long seconds) {
    Instant expiraEm = Fixtures.NOW.plusSeconds(seconds);
    return new Inventario.ReservaInventario(
        RESERVA,
        EVENTO,
        estado,
        expiraEm,
        List.of(
            new Inventario.ItemReserva(SETOR_NUMERADO, ASSENTO, new BigDecimal("250.00")),
            new Inventario.ItemReserva(SETOR_PISTA, null, new BigDecimal("120.00"))));
  }

  static Inventario.EventoInventario evento() {
    return new Inventario.EventoInventario(
        EVENTO,
        "Festival de Verão",
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        Map.of(SETOR_NUMERADO, "Cadeira Inferior", SETOR_PISTA, "Pista"));
  }
}
