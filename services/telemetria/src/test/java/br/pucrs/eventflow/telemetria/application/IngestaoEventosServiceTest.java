package br.pucrs.eventflow.telemetria.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.domain.EstadoReserva;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.ItemIngressoEmitido;
import br.pucrs.eventflow.telemetria.domain.ItemPedidoPago;
import br.pucrs.eventflow.telemetria.domain.ItemReserva;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import br.pucrs.eventflow.telemetria.domain.SetorPublicado;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import br.pucrs.eventflow.telemetria.domain.TipoSetor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IngestaoEventosServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T16:00:00Z");
  private static final UUID ID = UUID.randomUUID();

  @Test
  void ingestsNewEventsAndSkipsDuplicates() {
    EventoProcessadoRepository processados = mock(EventoProcessadoRepository.class);
    TelemetriaIngestaoRepository repo = mock(TelemetriaIngestaoRepository.class);
    ManipuladorEventoDominio handler = mock(ManipuladorEventoDominio.class);
    IngestaoEventosService service =
        new IngestaoEventosService(
            processados, repo, List.of(handler), Clock.fixed(NOW, ZoneOffset.UTC));

    EventoNavegacao nav =
        new EventoNavegacao(ID, ID, "sess-1", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW);
    when(processados.registrarSeNovo("telemetria", "e-1", "telemetria.navegacao", NOW))
        .thenReturn(true)
        .thenReturn(false);

    assertThat(service.ingerirNavegacao("e-1", "telemetria.navegacao", nav)).isTrue();
    assertThat(service.ingerirNavegacao("e-1", "telemetria.navegacao", nav)).isFalse();
    verify(repo).salvarNavegacao(nav);
    verify(handler).aoRegistrarNavegacao(nav);

    EventoPublicado pub =
        new EventoPublicado(
            ID,
            ID,
            "Show",
            NOW,
            "Arena",
            List.of(new SetorPublicado(ID, "Pista", TipoSetor.PISTA, 10)));
    when(processados.registrarSeNovo("telemetria", "e-2", "inventario.eventos", NOW))
        .thenReturn(true);
    assertThat(service.ingerirEventoPublicado("e-2", "inventario.eventos", pub)).isTrue();
    verify(repo).salvarEventoReferencia(pub);
    verify(handler).aoPublicarEvento(pub);

    EventoReserva res =
        new EventoReserva(
            ID,
            ID,
            ID,
            EstadoReserva.ATIVA,
            NOW,
            NOW.plusSeconds(600),
            null,
            List.of(new ItemReserva(ID, ID, null, BigDecimal.TEN)));
    when(processados.registrarSeNovo("telemetria", "e-3", "inventario.reservas", NOW))
        .thenReturn(true);
    assertThat(service.ingerirReserva("e-3", "inventario.reservas", res)).isTrue();
    verify(handler).aoAlterarReserva(res);

    PedidoPago paid =
        new PedidoPago(
            ID,
            ID,
            ID,
            ID,
            BigDecimal.TEN,
            NOW,
            List.of(new ItemPedidoPago(ID, ID, "Pista", null, null, BigDecimal.TEN)));
    when(processados.registrarSeNovo("telemetria", "e-4", "checkout.pedidos", NOW))
        .thenReturn(true);
    assertThat(service.ingerirPedidoPago("e-4", "checkout.pedidos", paid)).isTrue();
    verify(handler).aoPagarPedido(paid);

    IngressosEmitidos issued =
        new IngressosEmitidos(
            ID, ID, ID, NOW, List.of(new ItemIngressoEmitido(ID, ID, ID, null, "EF-1")));
    when(processados.registrarSeNovo("telemetria", "e-5", "emissao.ingressos", NOW))
        .thenReturn(false);
    assertThat(service.ingerirIngressosEmitidos("e-5", "emissao.ingressos", issued)).isFalse();
    verify(handler, never()).aoEmitirIngressos(issued);
  }
}
