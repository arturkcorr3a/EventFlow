package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.checkout.domain.EstadoPagamento;
import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pagamento;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionOperations;

/** Start of the payment and the synchronous answer of the gateway (US-30, design D7 and D8). */
class PagamentoServiceTest {

  static final String CARTAO = "4111111111111111";
  static final PagamentoSettings SETTINGS =
      new PagamentoSettings(Duration.ofSeconds(60), Duration.ofSeconds(10), 20);

  final PedidoRepository pedidos = mock(PedidoRepository.class);
  final PagamentoRepository pagamentos = mock(PagamentoRepository.class);
  final PedidoService pedidoService = mock(PedidoService.class);
  final GatewayPagamento gateway = mock(GatewayPagamento.class);
  final List<PagamentoIniciado> completed = new ArrayList<>();
  final IdempotentCompletion<PagamentoIniciado> completion = completed::add;
  final AtomicReference<Pagamento> stored = new AtomicReference<>();

  Pedido pedido = Fixtures.pedido(EstadoPedido.RESERVADO);

  @BeforeEach
  void setUp() {
    when(pedidos.findById(pedido.id())).thenAnswer(invocation -> Optional.of(pedido));
    when(pedidos.lockById(pedido.id())).thenAnswer(invocation -> Optional.of(pedido));
    when(gateway.aceitaChamadas()).thenReturn(true);
    when(pedidoService.transicionar(eq(pedido.id()), any()))
        .thenAnswer(
            invocation -> {
              MotivoTransicao motivo = invocation.getArgument(1);
              pedido = pedido.aplicar(motivo, Fixtures.NOW).pedido();
              return transicao(motivo, true);
            });
    doAnswer(
            invocation -> {
              stored.set(invocation.getArgument(0));
              return null;
            })
        .when(pagamentos)
        .insert(any());
    doAnswer(
            invocation -> {
              stored.set(invocation.getArgument(0));
              return null;
            })
        .when(pagamentos)
        .update(any());
    when(pagamentos.lockById(any())).thenAnswer(invocation -> Optional.ofNullable(stored.get()));
  }

  @Test
  void acceptedChargeLeavesTheOrderWaitingAndCompletesTheKey() {
    when(gateway.cobrar(any())).thenReturn(new GatewayPagamento.Aceita("t-1"));

    PagamentoIniciado iniciado =
        service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion);

    assertThat(iniciado.pedidoEstado()).isEqualTo(EstadoPedido.AGUARDANDO);
    assertThat(iniciado.pagamento().estado()).isEqualTo(EstadoPagamento.PENDENTE);
    assertThat(iniciado.pagamento().gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(iniciado.pagamento().valor()).isEqualByComparingTo("370.00");
    assertThat(completed).containsExactly(iniciado);
    ArgumentCaptor<GatewayPagamento.Cobranca> cobranca =
        ArgumentCaptor.forClass(GatewayPagamento.Cobranca.class);
    InOrder order = inOrder(pagamentos, pedidoService, gateway);
    order.verify(pagamentos).insert(any());
    order.verify(pedidoService).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_INICIADO);
    order.verify(gateway).cobrar(cobranca.capture());
    order.verify(pagamentos).update(any());
    assertThat(cobranca.getValue().pagamentoId()).isEqualTo(iniciado.pagamento().id());
    assertThat(cobranca.getValue().numeroCartao()).isEqualTo(CARTAO);
    assertThat(cobranca.getValue().toString()).doesNotContain(CARTAO);
  }

  @Test
  void timeoutKeepsTheAttemptPendingAndCompletesTheKey() {
    when(gateway.cobrar(any())).thenReturn(new GatewayPagamento.SemResposta("timeout"));

    PagamentoIniciado iniciado =
        service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion);

    assertThat(iniciado.pagamento().estado()).isEqualTo(EstadoPagamento.PENDENTE);
    assertThat(iniciado.pagamento().gatewayTransacaoId()).isNull();
    assertThat(iniciado.pedidoEstado()).isEqualTo(EstadoPedido.AGUARDANDO);
    assertThat(completed).hasSize(1);
    verify(pagamentos, never()).update(any());
  }

  @Test
  void gatewayErrorFailsTheAttemptAndGivesTheOrderBack() {
    when(gateway.cobrar(any())).thenReturn(new GatewayPagamento.Falhou("status 500"));

    assertThatThrownBy(
            () -> service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion))
        .isInstanceOf(PagamentoFalhouException.class);

    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.FALHA);
    verify(pedidoService).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_FALHOU);
    assertThat(pedido.estado()).isEqualTo(EstadoPedido.RESERVADO);
    assertThat(completed).isEmpty();
  }

  @Test
  void chargeNotSentIsUnavailable() {
    when(gateway.cobrar(any())).thenReturn(new GatewayPagamento.NaoEnviada("refused"));

    assertThatThrownBy(
            () -> service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion))
        .isInstanceOf(GatewayPagamentoIndisponivelException.class);

    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.FALHA);
    verify(pedidoService).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_FALHOU);
  }

  @Test
  void webhookThatCameFirstStandsOverTheFailure() {
    when(gateway.cobrar(any()))
        .thenAnswer(
            invocation -> {
              stored.set(stored.get().aprovar("t-1", Fixtures.NOW));
              return new GatewayPagamento.Falhou("status 500");
            });

    PagamentoIniciado iniciado =
        service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion);

    assertThat(iniciado.pagamento().estado()).isEqualTo(EstadoPagamento.APROVADO);
    verify(pedidoService, never()).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_FALHOU);
  }

  @Test
  void openCircuitRefusesBeforeAnything() {
    when(gateway.aceitaChamadas()).thenReturn(false);

    assertThatThrownBy(
            () -> service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion))
        .isInstanceOf(GatewayPagamentoIndisponivelException.class);

    verifyNoInteractions(pagamentos, pedidoService);
    verify(gateway, never()).cobrar(any());
  }

  @Test
  void orderOfAnotherCustomerIsNotFound() {
    assertThatThrownBy(
            () -> service(Fixtures.NOW).iniciar(pedido.id(), UUID.randomUUID(), CARTAO, completion))
        .isInstanceOf(PedidoNaoEncontradoException.class);
    verifyNoInteractions(gateway);
  }

  @Test
  void orderInTheWrongStateIsRefused() {
    pedido = Fixtures.pedido(EstadoPedido.AGUARDANDO);
    when(pedidos.findById(pedido.id())).thenReturn(Optional.of(pedido));
    assertThatThrownBy(
            () -> service(Fixtures.NOW).iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion))
        .isInstanceOf(PagamentoEmAndamentoException.class);

    for (EstadoPedido estado : List.of(EstadoPedido.PAGO, EstadoPedido.EXPIRADO)) {
      Pedido encerrado = Fixtures.pedido(estado);
      when(pedidos.findById(encerrado.id())).thenReturn(Optional.of(encerrado));
      assertThatThrownBy(
              () ->
                  service(Fixtures.NOW)
                      .iniciar(encerrado.id(), Fixtures.CLIENTE, CARTAO, completion))
          .isInstanceOf(PedidoEncerradoException.class);
    }
    verifyNoInteractions(gateway, pagamentos);
  }

  @Test
  void tooCloseToTheDeadlineIsRefused() {
    Instant trintaSegundosAntes = pedido.expiraEm().minusSeconds(30);

    assertThatThrownBy(
            () ->
                service(trintaSegundosAntes)
                    .iniciar(pedido.id(), Fixtures.CLIENTE, CARTAO, completion))
        .isInstanceOf(PrazoPagamentoEncerradoException.class);
    verifyNoInteractions(gateway, pagamentos, pedidoService);
  }

  PagamentoService service(Instant now) {
    return new PagamentoService(
        pedidos,
        pagamentos,
        pedidoService,
        gateway,
        TransactionOperations.withoutTransaction(),
        SETTINGS,
        Clock.fixed(now, ZoneOffset.UTC));
  }

  TransicaoPedido transicao(MotivoTransicao motivo, boolean aceita) {
    return new TransicaoPedido(
        UUID.randomUUID(),
        pedido.id(),
        pedido.estado(),
        motivo.destino(),
        aceita,
        motivo,
        Fixtures.NOW);
  }
}
