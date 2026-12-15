package br.pucrs.eventflow.telemetria.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.domain.AtualizacaoMetrica;
import br.pucrs.eventflow.telemetria.domain.EstadoReserva;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IncrementoMetrica;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.ItemIngressoEmitido;
import br.pucrs.eventflow.telemetria.domain.ItemPedidoPago;
import br.pucrs.eventflow.telemetria.domain.ItemReserva;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AgregadorMetricasServiceTest {

  private static final UUID EVENTO_ID = UUID.randomUUID();
  private static final UUID SETOR_A = UUID.randomUUID();
  private static final UUID SETOR_B = UUID.randomUUID();

  @Test
  void aggregatesOnlyVisualizacaoAsVisitsAndIgnoresOtherNavigationTypes() {
    MetricasRepository repo = mock(MetricasRepository.class);
    Instant bucket = Instant.parse("2026-12-01T15:02:00Z");
    MetricaJanela snapshot =
        new MetricaJanela(EVENTO_ID, bucket, 1, 0, BigDecimal.ZERO, 0, 0, 0, 0);
    when(repo.buscarJanela(EVENTO_ID, bucket)).thenReturn(Optional.of(snapshot));
    when(repo.listarJanelas(EVENTO_ID, null, null)).thenReturn(List.of(snapshot));
    when(repo.listarOcupacaoSetores(EVENTO_ID)).thenReturn(List.of());

    List<AtualizacaoMetrica> updates = new ArrayList<>();
    AgregadorMetricasService service = new AgregadorMetricasService(repo, List.of(updates::add));
    Instant t = Instant.parse("2026-12-01T15:02:45Z");
    service.aoRegistrarNavegacao(
        new EventoNavegacao(
            UUID.randomUUID(), EVENTO_ID, "s1", null, TipoNavegacao.SELECAO_ASSENTO, SETOR_A, t));
    verify(repo, never()).incrementarJanela(any(), any(), any());

    service.aoRegistrarNavegacao(
        new EventoNavegacao(
            UUID.randomUUID(), EVENTO_ID, "s1", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, t));

    verify(repo).incrementarJanela(EVENTO_ID, bucket, IncrementoMetrica.visita());
    assertThat(updates).hasSize(1);
    assertThat(updates.get(0).janelaInicio()).isEqualTo(bucket);
  }

  @Test
  void aggregatesPaidOrderByEventTimeAndGroupsPlacesPerSector() {
    MetricasRepository repo = mock(MetricasRepository.class);
    AgregadorMetricasService service = new AgregadorMetricasService(repo, List.of());
    Instant pagoEm = Instant.parse("2026-12-01T15:07:31Z");
    Instant bucket = Instant.parse("2026-12-01T15:07:00Z");
    PedidoPago pedido =
        new PedidoPago(
            UUID.randomUUID(),
            UUID.randomUUID(),
            EVENTO_ID,
            UUID.randomUUID(),
            new BigDecimal("350.00"),
            pagoEm,
            List.of(
                new ItemPedidoPago(
                    UUID.randomUUID(), SETOR_A, "Pista", null, null, new BigDecimal("100.00")),
                new ItemPedidoPago(
                    UUID.randomUUID(), SETOR_A, "Pista", null, null, new BigDecimal("100.00")),
                new ItemPedidoPago(
                    UUID.randomUUID(), SETOR_B, "VIP", null, null, new BigDecimal("150.00"))));

    service.aoPagarPedido(pedido);

    verify(repo)
        .incrementarJanela(
            EVENTO_ID, bucket, IncrementoMetrica.pedidoPago(new BigDecimal("350.00")));
    verify(repo).incrementarSetor(EVENTO_ID, SETOR_A, bucket, 2);
    verify(repo).incrementarSetor(EVENTO_ID, SETOR_B, bucket, 1);
  }

  @Test
  void aggregatesReservationsAndIssuedTicketsIntoTheirEventTimeWindows() {
    MetricasRepository repo = mock(MetricasRepository.class);
    AgregadorMetricasService service = new AgregadorMetricasService(repo, List.of());
    Instant criada = Instant.parse("2026-12-01T15:00:10Z");
    Instant expira = Instant.parse("2026-12-01T15:10:10Z");
    Instant cancelada = Instant.parse("2026-12-01T15:04:20Z");
    Instant emitido = Instant.parse("2026-12-01T15:05:55Z");
    ItemReserva item = new ItemReserva(SETOR_A, UUID.randomUUID(), null, BigDecimal.TEN);

    service.aoAlterarReserva(
        new EventoReserva(
            UUID.randomUUID(),
            EVENTO_ID,
            UUID.randomUUID(),
            EstadoReserva.ATIVA,
            criada,
            expira,
            null,
            List.of(item)));
    service.aoAlterarReserva(
        new EventoReserva(
            UUID.randomUUID(),
            EVENTO_ID,
            UUID.randomUUID(),
            EstadoReserva.EXPIRADA,
            criada,
            expira,
            expira,
            List.of(item)));
    service.aoAlterarReserva(
        new EventoReserva(
            UUID.randomUUID(),
            EVENTO_ID,
            UUID.randomUUID(),
            EstadoReserva.CANCELADA,
            criada,
            expira,
            cancelada,
            List.of(item)));
    service.aoEmitirIngressos(
        new IngressosEmitidos(
            UUID.randomUUID(),
            EVENTO_ID,
            UUID.randomUUID(),
            emitido,
            List.of(
                new ItemIngressoEmitido(UUID.randomUUID(), UUID.randomUUID(), SETOR_A, null, "C1"),
                new ItemIngressoEmitido(
                    UUID.randomUUID(), UUID.randomUUID(), SETOR_A, null, "C2"))));

    verify(repo)
        .incrementarJanela(
            EVENTO_ID, Instant.parse("2026-12-01T15:00:00Z"), IncrementoMetrica.reservaCriada());
    verify(repo)
        .incrementarJanela(
            EVENTO_ID, Instant.parse("2026-12-01T15:10:00Z"), IncrementoMetrica.reservaExpirada());
    verify(repo)
        .incrementarJanela(
            EVENTO_ID, Instant.parse("2026-12-01T15:04:00Z"), IncrementoMetrica.reservaCancelada());
    verify(repo)
        .incrementarJanela(
            EVENTO_ID,
            Instant.parse("2026-12-01T15:05:00Z"),
            IncrementoMetrica.ingressosEmitidos(2));

    when(repo.listarJanelas(EVENTO_ID, null, null)).thenReturn(List.of());
    when(repo.listarOcupacaoSetores(EVENTO_ID))
        .thenReturn(List.of(new OcupacaoSetor(SETOR_A, "Pista", 100, 10)));
    assertThat(service.consultarAcumulado(EVENTO_ID).ocupacaoSetores()).hasSize(1);
  }
}
