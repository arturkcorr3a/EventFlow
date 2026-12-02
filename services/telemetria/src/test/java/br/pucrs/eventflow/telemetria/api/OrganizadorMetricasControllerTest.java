package br.pucrs.eventflow.telemetria.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.application.PainelOrganizadorService;
import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.PainelOrganizador;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

class OrganizadorMetricasControllerTest {

  private static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

  @Test
  void listsEventsAndReturnsMetricsOrNotFound() {
    PainelOrganizadorService service = mock(PainelOrganizadorService.class);
    OrganizadorMetricasController controller = new OrganizadorMetricasController(service);
    UUID orgId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    Jwt jwt = jwt(orgId);

    when(service.listarEventos(orgId)).thenReturn(List.of(new EventoResumo(eventoId, "Show")));
    assertThat(controller.listarEventos(jwt)).hasSize(1);

    MetricaJanela janela =
        new MetricaJanela(eventoId, NOW, 2, 1, new BigDecimal("100.00"), 1, 0, 0, 1);
    PainelOrganizador painel =
        new PainelOrganizador(
            eventoId,
            "Show",
            MetricasAcumuladas.de(eventoId, List.of(janela), List.of()),
            List.of(janela));
    when(service.consultarPainel(eventoId, orgId, null, null)).thenReturn(Optional.of(painel));

    var ok = controller.consultarMetricas(eventoId, null, null, jwt);
    assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(ok.getBody().eventoNome()).isEqualTo("Show");
    assertThat(ok.getBody().acumulado().taxaConversao()).isEqualByComparingTo("0.5000");

    UUID otherEvent = UUID.randomUUID();
    when(service.consultarPainel(otherEvent, orgId, null, null)).thenReturn(Optional.empty());
    assertThat(controller.consultarMetricas(otherEvent, null, null, jwt).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);

    assertThatThrownBy(() -> controller.consultarMetricas(eventoId, "not-a-date", null, jwt))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  private static Jwt jwt(UUID subject) {
    return Jwt.withTokenValue("token")
        .header("alg", "RS256")
        .subject(subject.toString())
        .issuedAt(NOW)
        .expiresAt(NOW.plusSeconds(300))
        .build();
  }
}
