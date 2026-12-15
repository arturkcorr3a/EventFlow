package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The payment webhook applied once, by the state of the attempt (US-30, design D6). */
class NotificacaoPagamentoServiceTest {

  static final Duration MARGEM = Duration.ofSeconds(10);

  final EventoProcessadoRepository eventos = mock(EventoProcessadoRepository.class);
  final PedidoRepository pedidos = mock(PedidoRepository.class);
  final PagamentoRepository pagamentos = mock(PagamentoRepository.class);
  final PedidoService pedidoService = mock(PedidoService.class);
  final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  final NotificacaoPagamentoService service =
      new NotificacaoPagamentoService(
          eventos,
          pedidos,
          pagamentos,
          pedidoService,
          new PagamentoSettings(Duration.ofSeconds(60), MARGEM, 20),
          new EstornoMetricas(metrics),
          Clock.fixed(Fixtures.NOW, ZoneOffset.UTC));

  final Pedido pedido = Fixtures.pedido(EstadoPedido.AGUARDANDO);
  final AtomicReference<Pagamento> stored =
      new AtomicReference<>(Pagamento.iniciar(pedido.id(), new BigDecimal("370.00"), Fixtures.NOW));

  @BeforeEach
  void setUp() {
    when(eventos.registrarSeNovo(any(), any(), any(), any())).thenReturn(true);
    when(pedidos.lockById(pedido.id())).thenReturn(Optional.of(pedido));
    when(pagamentos.findById(any())).thenAnswer(invocation -> Optional.of(stored.get()));
    when(pagamentos.lockById(any())).thenAnswer(invocation -> Optional.of(stored.get()));
    doAnswer(
            invocation -> {
              stored.set(invocation.getArgument(0));
              return null;
            })
        .when(pagamentos)
        .update(any());
  }

  @Test
  void approvalInTimePaysTheOrder() {
    aceita(MotivoTransicao.PAGAMENTO_APROVADO, true);

    assertThat(service.processar(aprovado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.APLICADO);

    verify(eventos).registrarSeNovo("checkout", "w-1", "webhook", Fixtures.NOW);
    verify(pedidoService).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_APROVADO, MARGEM);
    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.APROVADO);
    assertThat(stored.get().gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(estornos("solicitado")).isZero();
  }

  @Test
  void lateApprovalIsRefunded() {
    aceita(MotivoTransicao.PAGAMENTO_APROVADO, false);

    assertThat(service.processar(aprovado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.ESTORNO_PENDENTE);

    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.ESTORNO_PENDENTE);
    assertThat(stored.get().gatewayTransacaoId()).isEqualTo("t-1");
    assertThat(estornos("solicitado")).isEqualTo(1.0);
  }

  @Test
  void approvalOfFailedAttemptIsRefundedWithoutTouchingTheOrder() {
    stored.set(stored.get().falhar(Fixtures.NOW));

    assertThat(service.processar(aprovado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.ESTORNO_PENDENTE);

    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.ESTORNO_PENDENTE);
    verifyNoInteractions(pedidoService);
  }

  @Test
  void refusalGivesTheOrderBack() {
    aceita(MotivoTransicao.PAGAMENTO_RECUSADO, true);

    assertThat(service.processar(recusado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.APLICADO);

    assertThat(stored.get().estado()).isEqualTo(EstadoPagamento.RECUSADO);
    assertThat(stored.get().motivoRecusa()).isEqualTo("CARTAO_RECUSADO");
    verify(pedidoService).transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_RECUSADO);
  }

  @Test
  void repeatedWebhookHasNoEffect() {
    when(eventos.registrarSeNovo(any(), any(), any(), any())).thenReturn(false);

    assertThat(service.processar(aprovado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.REPETIDO);

    verifyNoInteractions(pagamentos, pedidoService);
  }

  @Test
  void unknownPaymentHasNoEffect() {
    when(pagamentos.findById(any())).thenReturn(Optional.empty());
    when(pagamentos.findByTransacaoId("t-1")).thenReturn(Optional.empty());

    assertThat(service.processar(aprovado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.DESCONHECIDO);

    verifyNoInteractions(pedidoService);
    verify(pagamentos, never()).update(any());
  }

  @Test
  void paymentIsFoundByTheChargeWhenTheReferenceIsNotAnId() {
    stored.set(stored.get().comTransacao("t-1"));
    when(pagamentos.findByTransacaoId("t-1")).thenReturn(Optional.of(stored.get()));
    aceita(MotivoTransicao.PAGAMENTO_APROVADO, true);

    NotificacaoPagamento semReferencia =
        new NotificacaoPagamento(
            "w-2",
            "t-1",
            "pag-externo",
            NotificacaoPagamento.Resultado.APROVADO,
            null,
            BigDecimal.TEN,
            Fixtures.NOW);

    assertThat(service.processar(semReferencia))
        .isEqualTo(NotificacaoPagamentoService.Efeito.APLICADO);
    verify(pagamentos, never()).findById(any());
  }

  @Test
  void decidedAttemptIgnoresAnotherNotification() {
    stored.set(stored.get().aprovar("t-1", Fixtures.NOW));

    assertThat(service.processar(recusado()))
        .isEqualTo(NotificacaoPagamentoService.Efeito.IGNORADO);

    verifyNoInteractions(pedidoService);
  }

  void aceita(MotivoTransicao motivo, boolean aceita) {
    TransicaoPedido transicao =
        new TransicaoPedido(
            UUID.randomUUID(),
            pedido.id(),
            EstadoPedido.AGUARDANDO,
            motivo.destino(),
            aceita,
            motivo,
            Fixtures.NOW);
    when(pedidoService.transicionar(eq(pedido.id()), eq(motivo))).thenReturn(transicao);
    when(pedidoService.transicionar(eq(pedido.id()), eq(motivo), any())).thenReturn(transicao);
  }

  NotificacaoPagamento aprovado() {
    return new NotificacaoPagamento(
        "w-1",
        "t-1",
        stored.get().id().toString(),
        NotificacaoPagamento.Resultado.APROVADO,
        null,
        new BigDecimal("370.00"),
        Fixtures.NOW);
  }

  NotificacaoPagamento recusado() {
    return new NotificacaoPagamento(
        "w-3",
        "t-1",
        stored.get().id().toString(),
        NotificacaoPagamento.Resultado.RECUSADO,
        "CARTAO_RECUSADO",
        new BigDecimal("370.00"),
        Fixtures.NOW);
  }

  double estornos(String resultado) {
    var counter = metrics.find(EstornoMetricas.METRIC).tag("resultado", resultado).counter();
    return counter == null ? 0 : counter.count();
  }
}
