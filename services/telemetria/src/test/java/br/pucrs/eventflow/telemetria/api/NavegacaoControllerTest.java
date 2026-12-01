package br.pucrs.eventflow.telemetria.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.api.NavegacaoController.ItemNavegacaoRequest;
import br.pucrs.eventflow.telemetria.api.NavegacaoController.LoteNavegacaoRequest;
import br.pucrs.eventflow.telemetria.application.ColetaNavegacaoService;
import br.pucrs.eventflow.telemetria.domain.LoteNavegacao;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class NavegacaoControllerTest {

  private static final Instant NOW = Instant.parse("2026-12-01T15:30:00Z");

  @Test
  void acceptsAnonymousBatchAndFillsDefaultTimestamp() {
    ColetaNavegacaoService service = mock(ColetaNavegacaoService.class);
    when(service.agora()).thenReturn(NOW);
    NavegacaoController controller = new NavegacaoController(service);
    UUID eventoId = UUID.randomUUID();
    LoteNavegacaoRequest request =
        new LoteNavegacaoRequest(
            "sess-anon",
            List.of(
                new ItemNavegacaoRequest(eventoId, TipoNavegacao.VISUALIZACAO_EVENTO, null, null)));

    ResponseEntity<Void> response = controller.coletar(request, null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    ArgumentCaptor<LoteNavegacao> captor = ArgumentCaptor.forClass(LoteNavegacao.class);
    verify(service).coletar(captor.capture());
    assertThat(captor.getValue().clienteId()).isNull();
    assertThat(captor.getValue().itens().get(0).ocorridoEm()).isEqualTo(NOW);
  }

  @Test
  void extractsClienteIdFromJwtSubject() {
    ColetaNavegacaoService service = mock(ColetaNavegacaoService.class);
    when(service.agora()).thenReturn(NOW);
    NavegacaoController controller = new NavegacaoController(service);
    UUID clienteId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .subject(clienteId.toString())
            .issuedAt(NOW)
            .expiresAt(NOW.plusSeconds(300))
            .build();
    LoteNavegacaoRequest request =
        new LoteNavegacaoRequest(
            "sess-auth",
            List.of(new ItemNavegacaoRequest(eventoId, TipoNavegacao.INICIO_CHECKOUT, null, NOW)));

    ResponseEntity<Void> response = controller.coletar(request, jwt);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    ArgumentCaptor<LoteNavegacao> captor = ArgumentCaptor.forClass(LoteNavegacao.class);
    verify(service).coletar(captor.capture());
    assertThat(captor.getValue().clienteId()).isEqualTo(clienteId);
  }

  @Test
  void rejectsMissingEventsList() {
    ColetaNavegacaoService service = mock(ColetaNavegacaoService.class);
    NavegacaoController controller = new NavegacaoController(service);

    assertThatThrownBy(() -> controller.coletar(new LoteNavegacaoRequest("sess", null), null))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }
}
