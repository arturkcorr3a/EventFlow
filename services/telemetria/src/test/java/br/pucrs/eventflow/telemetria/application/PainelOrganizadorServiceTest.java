package br.pucrs.eventflow.telemetria.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import br.pucrs.eventflow.telemetria.domain.PainelOrganizador;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PainelOrganizadorServiceTest {

  private static final UUID ORG_A = UUID.randomUUID();
  private static final UUID ORG_B = UUID.randomUUID();
  private static final UUID EVENTO_ID = UUID.randomUUID();

  @Test
  void returnsDashboardOnlyForOwnerAndRejectsInvalidPeriod() {
    MetricasRepository repo = mock(MetricasRepository.class);
    Instant m1 = Instant.parse("2026-12-01T15:00:00Z");
    MetricaJanela w1 = new MetricaJanela(EVENTO_ID, m1, 4, 2, new BigDecimal("200.00"), 2, 0, 0, 1);
    OcupacaoSetor pista = new OcupacaoSetor(UUID.randomUUID(), "Pista", 100, 2);

    when(repo.buscarEventoDoOrganizador(EVENTO_ID, ORG_A))
        .thenReturn(Optional.of(new EventoResumo(EVENTO_ID, "Rock Fest")));
    when(repo.buscarEventoDoOrganizador(EVENTO_ID, ORG_B)).thenReturn(Optional.empty());
    when(repo.listarJanelas(EVENTO_ID, null, null)).thenReturn(List.of(w1));
    when(repo.listarOcupacaoSetores(EVENTO_ID)).thenReturn(List.of(pista));

    PainelOrganizadorService service = new PainelOrganizadorService(repo);
    Optional<PainelOrganizador> painel = service.consultarPainel(EVENTO_ID, ORG_A, null, null);
    assertThat(painel).isPresent();
    assertThat(painel.get().eventoNome()).isEqualTo("Rock Fest");
    assertThat(painel.get().acumulado().taxaConversao()).isEqualByComparingTo("0.2500");
    assertThat(painel.get().janelas()).containsExactly(w1);

    assertThat(service.consultarPainel(EVENTO_ID, ORG_B, null, null)).isEmpty();
    assertThat(service.pertenceAoOrganizador(EVENTO_ID, ORG_A)).isTrue();
    assertThat(service.pertenceAoOrganizador(EVENTO_ID, ORG_B)).isFalse();

    assertThatThrownBy(() -> service.consultarPainel(EVENTO_ID, ORG_A, m1.plusSeconds(120), m1))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }
}
