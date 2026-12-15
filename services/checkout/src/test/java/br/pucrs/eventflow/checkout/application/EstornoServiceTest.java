package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.checkout.domain.EstadoPagamento;
import br.pucrs.eventflow.checkout.domain.Pagamento;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The refund worker (US-30, design D3). */
class EstornoServiceTest {

  final PagamentoRepository pagamentos = mock(PagamentoRepository.class);
  final GatewayPagamento gateway = mock(GatewayPagamento.class);
  final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  final EstornoService service =
      new EstornoService(
          pagamentos,
          gateway,
          new PagamentoSettings(Duration.ofSeconds(60), Duration.ofSeconds(10), 5),
          new EstornoMetricas(metrics),
          Clock.fixed(Fixtures.NOW, ZoneOffset.UTC));

  final Pagamento pendente =
      Pagamento.iniciar(UUID.randomUUID(), BigDecimal.TEN, Fixtures.NOW)
          .exigirEstorno("t-1", Fixtures.NOW);

  @Test
  void confirmedRefundIsStored() {
    when(pagamentos.findEstornosPendentes(5)).thenReturn(List.of(pendente));
    when(gateway.estornar("t-1", "estorno-" + pendente.id())).thenReturn(true);
    when(pagamentos.concluirEstorno(any())).thenReturn(true);

    assertThat(service.estornarPendentes()).isEqualTo(1);

    ArgumentCaptor<Pagamento> estornado = ArgumentCaptor.forClass(Pagamento.class);
    verify(pagamentos).concluirEstorno(estornado.capture());
    assertThat(estornado.getValue().estado()).isEqualTo(EstadoPagamento.ESTORNADO);
    assertThat(estornado.getValue().estornadoEm()).isEqualTo(Fixtures.NOW);
    assertThat(count("concluido")).isEqualTo(1.0);
  }

  @Test
  void refusedRefundStaysPendingForTheNextRun() {
    when(pagamentos.findEstornosPendentes(5)).thenReturn(List.of(pendente));
    when(gateway.estornar(any(), any())).thenReturn(false);

    assertThat(service.estornarPendentes()).isZero();

    verify(pagamentos, never()).concluirEstorno(any());
    assertThat(count("falha")).isEqualTo(1.0);
  }

  @Test
  void refundDoneByAnotherInstanceIsNotCountedTwice() {
    when(pagamentos.findEstornosPendentes(5)).thenReturn(List.of(pendente));
    when(gateway.estornar(any(), any())).thenReturn(true);
    when(pagamentos.concluirEstorno(any())).thenReturn(false);

    assertThat(service.estornarPendentes()).isZero();
    assertThat(count("concluido")).isZero();
  }

  double count(String resultado) {
    var counter = metrics.find(EstornoMetricas.METRIC).tag("resultado", resultado).counter();
    return counter == null ? 0 : counter.count();
  }
}
