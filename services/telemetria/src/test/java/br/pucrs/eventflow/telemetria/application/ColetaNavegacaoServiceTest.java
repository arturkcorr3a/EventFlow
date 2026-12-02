package br.pucrs.eventflow.telemetria.application;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.ItemNavegacao;
import br.pucrs.eventflow.telemetria.domain.LoteNavegacao;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ColetaNavegacaoServiceTest {

  @Test
  void publishesEveryItemWithDistinctEventIds() {
    Instant now = Instant.parse("2026-12-01T15:00:00Z");
    List<EventoNavegacao> published = new ArrayList<>();
    ColetaNavegacaoService service =
        new ColetaNavegacaoService(published::add, Clock.fixed(now, ZoneOffset.UTC));
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();
    UUID clienteId = UUID.randomUUID();
    LoteNavegacao batch =
        new LoteNavegacao(
            "sess-1",
            clienteId,
            List.of(
                new ItemNavegacao(eventoId, TipoNavegacao.VISUALIZACAO_EVENTO, null, now),
                new ItemNavegacao(eventoId, TipoNavegacao.SELECAO_ASSENTO, setorId, now)));

    service.coletar(batch);

    assertThat(published).hasSize(2);
    assertThat(published.get(0).id()).isNotEqualTo(published.get(1).id());
    assertThat(published.get(0).clienteId()).isEqualTo(clienteId);
    assertThat(published.get(1).setorId()).isEqualTo(setorId);
    assertThat(service.agora()).isEqualTo(now);
  }
}
